package me.maxistar.gitsy;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import java.net.URI;

public final class OAuthCallbackActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Uri data = getIntent().getData();
        try {
            if (data != null && OAuthDestination.matchesCallback(URI.create(data.toString()))
                    && data.getQueryParameters("state").size() == 1
                    && data.getQueryParameters("code").size() <= 1) {
                Intent target = new Intent(this, OAuthActivity.class);
                target.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                target.putExtra("state", data.getQueryParameter("state"));
                target.putExtra("code", data.getQueryParameter("code"));
                startActivity(target);
            }
        } catch (IllegalArgumentException ignored) {
            // Discard malformed links without logging the incoming URI.
        }
        finish();
    }
}
