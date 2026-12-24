package com.turkerozturk.dtt.mobile;

import android.os.Bundle;
import android.widget.LinearLayout;

/** Static usage explanation for the system Health Connect permissions screen. */
public final class StepsPrivacyActivity extends Screen {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout body = inset(16);
        LinearLayout card = card(body);
        title(card, getString(R.string.health_privacy));
        info(card, getString(R.string.health_tip));
        info(card, getString(R.string.health_details));
        card.addView(primary(getString(R.string.close), this::finish));
        root.addView(scroll(body));
    }
}
