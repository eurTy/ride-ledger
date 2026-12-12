package com.rideledger;

import android.widget.TextView;

final class LedgerIcon {
    private LedgerIcon() {}

    static void trailing(TextView label, int icon) {
        label.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, icon, 0);
        label.setCompoundDrawablePadding(Math.round(3 * label.getResources().getDisplayMetrics().density));
    }
}
