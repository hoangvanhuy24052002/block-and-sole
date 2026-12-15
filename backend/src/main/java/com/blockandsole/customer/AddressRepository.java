package com.blockandsole.customer;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface AddressRepository extends JpaRepository<Address, Long> {

    @Query("select a from Address a where a.userId = :userId order by a.defaultAddress desc, a.createdAt desc, a.id desc")
    List<Address> findForUser(@Param("userId") long userId);

    /** Ownership is part of the lookup: another user's id behaves like a missing address. */
    @Query("select a from Address a where a.id = :id and a.userId = :userId")
    Optional<Address> findOwned(@Param("id") long id, @Param("userId") long userId);

    long countByUserId(long userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Address a set a.defaultAddress = false where a.userId = :userId and a.defaultAddress = true")
    void clearDefault(@Param("userId") long userId);
}
