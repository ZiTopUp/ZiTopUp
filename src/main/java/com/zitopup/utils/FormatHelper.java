package com.zitopup.utils;

import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * Shared formatting helpers to keep command outputs consistent.
 */
public final class FormatHelper {

    private FormatHelper() {}

    public static String number(long value, String pattern) {
        return new DecimalFormat(pattern).format(value);
    }

    public static String number(double value, String pattern) {
        return new DecimalFormat(pattern).format(value);
    }

    public static String date(long timestamp, String pattern) {
        return new SimpleDateFormat(pattern).format(new Date(timestamp));
    }
}
