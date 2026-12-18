package com.blockandsole.returns;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.returns.ReturnApi.NewReturn;
import com.blockandsole.returns.ReturnApi.Options;
import com.blockandsole.returns.ReturnApi.ReturnPage;
import com.blockandsole.returns.ReturnApi.ReturnView;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in customer's returns. Another account's order or return answers 404, never 403. */
@RestController
@RequestMapping("/api/v1/account")
@PreAuthorize("hasAuthority('returns.request')")
@Tag(name = "Returns")
class ReturnController {

    static final int MAX_PAGE_SIZE = 50;

    private final ReturnService returns;

    ReturnController(ReturnService returns) {
        this.returns = returns;
    }

    @GetMapping("/returns")
    ResponseEntity<ReturnPage> list(@RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int pageSize) {
        return noStore(returns.list(CurrentUser.id(), Math.max(1, page), Math.min(MAX_PAGE_SIZE, Math.max(1, pageSize))));
    }

    @GetMapping("/returns/{returnNumber}")
    ResponseEntity<ReturnView> get(@PathVariable String returnNumber) {
        return noStore(returns.own(returnNumber, CurrentUser.id()));
    }

    @GetMapping("/orders/{orderNumber}/return-options")
    ResponseEntity<Options> options(@PathVariable String orderNumber) {
        return noStore(returns.options(returns.ownOrder(orderNumber, CurrentUser.id())));
    }

    @PostMapping("/orders/{orderNumber}/returns")
    ResponseEntity<ReturnView> create(@PathVariable String orderNumber, @Valid @RequestBody NewReturn body) {
        ReturnView view = returns.create(returns.ownOrder(orderNumber, CurrentUser.id()), body);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(view);
    }

    static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
