package com.blockandsole.customer;

import com.blockandsole.auth.AuthProperties;
import com.blockandsole.customer.AccountApi.AddressRequest;
import com.blockandsole.customer.AccountApi.AddressView;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A customer's saved addresses. Every lookup includes the owner's id, so another customer's
 * address id answers 404 exactly like a missing one. The first address becomes the default,
 * and deleting the default promotes the most recent remaining address.
 */
@Service
class AddressService {

    private final AddressRepository addresses;
    private final AuthProperties properties;
    private final Clock clock;

    AddressService(AddressRepository addresses, AuthProperties properties, Clock clock) {
        this.addresses = addresses;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    List<AddressView> list(long userId) {
        return addresses.findForUser(userId).stream().map(AddressService::view).toList();
    }

    @Transactional
    AddressView create(long userId, AddressRequest request) {
        AddressValues values = normalise(request);
        long count = addresses.countByUserId(userId);
        if (count >= properties.maxAddresses()) {
            throw new ApiException(ErrorCode.LIMIT_REACHED,
                    "You can save up to " + properties.maxAddresses() + " addresses. Delete one to add another.");
        }
        Instant now = clock.instant();
        if (request.makeDefault() && count > 0) {
            addresses.clearDefault(userId);
        }
        Address address = new Address(userId, now);
        address.apply(values, now);
        address.setDefault(request.makeDefault() || count == 0, now);
        return view(addresses.saveAndFlush(address));
    }

    @Transactional
    AddressView update(long userId, long addressId, AddressRequest request) {
        AddressValues values = normalise(request);
        Instant now = clock.instant();
        if (request.makeDefault()) {
            addresses.clearDefault(userId);
        }
        Address address = owned(userId, addressId);
        address.apply(values, now);
        if (request.makeDefault()) {
            address.setDefault(true, now);
        }
        return view(addresses.saveAndFlush(address));
    }

    @Transactional
    AddressView makeDefault(long userId, long addressId) {
        owned(userId, addressId);
        addresses.clearDefault(userId);
        Address address = owned(userId, addressId);
        address.setDefault(true, clock.instant());
        return view(addresses.saveAndFlush(address));
    }

    @Transactional
    void delete(long userId, long addressId) {
        Address address = owned(userId, addressId);
        boolean wasDefault = address.isDefault();
        addresses.delete(address);
        addresses.flush();
        if (wasDefault) {
            addresses.findForUser(userId).stream().findFirst()
                    .ifPresent(next -> next.setDefault(true, clock.instant()));
        }
    }

    private Address owned(long userId, long addressId) {
        return addresses.findOwned(addressId, userId).orElseThrow(() -> ApiException.notFound("Address"));
    }

    private static AddressValues normalise(AddressRequest r) {
        String postal = PostalCode.normalise(r.postalCode()).orElseThrow(() -> new ApiException(
                ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                List.of(new FieldErrorDto("postalCode", "PostalCode", "Enter a Canadian postal code, like A1A 1A1."))));
        return new AddressValues(r.firstName().strip(), r.lastName().strip(), ProfileService.blankToNull(r.company()),
                r.line1().strip(), ProfileService.blankToNull(r.line2()), r.city().strip(), r.province(), postal,
                ProfileService.blankToNull(r.phone()));
    }

    private static AddressView view(Address a) {
        return new AddressView(a.id(), a.firstName(), a.lastName(), a.company(), a.line1(), a.line2(), a.city(),
                a.province(), a.postalCode(), a.country(), a.phone(), a.isDefault());
    }
}
