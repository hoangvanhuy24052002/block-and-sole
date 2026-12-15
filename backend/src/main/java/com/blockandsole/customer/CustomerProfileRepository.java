package com.blockandsole.customer;

import org.springframework.data.jpa.repository.JpaRepository;

interface CustomerProfileRepository extends JpaRepository<CustomerProfile, Long> {
}
