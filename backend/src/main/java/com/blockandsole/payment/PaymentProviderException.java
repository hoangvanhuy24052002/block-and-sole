package com.blockandsole.payment;

/** The payment provider could not be reached or refused a call. The outbox retries provider work. */
public class PaymentProviderException extends RuntimeException {
    public PaymentProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
