package com.blockandsole.auth;

/**
 * INVITED: a staff invitation not yet accepted (no usable password). SUSPENDED: a customer account staff
 * paused with a reason. DISABLED: a staff account switched off, or a closed account.
 */
enum UserStatus {
    ACTIVE, INVITED, SUSPENDED, DISABLED,
    /** Removed by the person (D113): an empty placeholder kept so orders and history keep their links. */
    DELETED
}
