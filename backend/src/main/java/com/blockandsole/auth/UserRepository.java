package com.blockandsole.auth;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface UserRepository extends JpaRepository<User, Long> {

    /** {@code email} must already be lower case; the column is stored lower case. */
    Optional<User> findByEmail(String email);

    /** Locks the row so concurrent wrong passwords are all counted. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.email = :email")
    Optional<User> findByEmailForUpdate(@Param("email") String email);

    @Query(value = """
            SELECT count(*) FROM app_user u JOIN user_role r ON r.user_id = u.id
            WHERE r.role_code = 'ADMIN' AND u.status = 'ACTIVE'
            """, nativeQuery = true)
    long countActiveAdmins();
}
