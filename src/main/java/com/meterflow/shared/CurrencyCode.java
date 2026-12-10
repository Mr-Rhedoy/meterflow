package com.meterflow.shared;

/** Supported billing currencies. Both have two minor-unit digits (paisa / cents). */
public enum CurrencyCode {
    BDT, USD;

    public int minorDigits() {
        return 2;
    }
}
