package com.blockandsole.customer;

/** Address fields after trimming and normalising; blank optional fields are {@code null}. */
record AddressValues(String firstName, String lastName, String company, String line1, String line2, String city,
                     String province, String postalCode, String phone) {
}
