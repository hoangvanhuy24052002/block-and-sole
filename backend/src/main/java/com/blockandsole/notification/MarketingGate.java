package com.blockandsole.notification;

/** Asked just before a waiting marketing email goes out: the person may have left since it was queued (D149). */
public interface MarketingGate {

    /** Whether the email with this one-click unsubscribe address is still wanted. */
    boolean stillWanted(String oneClickAddress);
}
