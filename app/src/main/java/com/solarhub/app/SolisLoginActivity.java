package com.solarhub.app;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.solarhub.app.core.Diag;
import com.solarhub.app.core.Settings;
import com.solarhub.app.core.SourceReading;

import java.util.List;

/**
 * Shows the real SolisCloud sign-in page. The app fills in the saved e-mail and password;
 * the user ticks the privacy box, solves the captcha and taps Log in. As soon as the
 * portal loads the plant list, the app knows the sign-in worked and closes this screen.
 */
public class SolisLoginActivity extends Activity {
    private WebView web;
    private TextView status;
    private boolean done;
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final Store store = new Store(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.parseColor("#1F2A37"));
        int pad = dp(10);
        bar.setPadding(pad, pad, pad, pad);

        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(14);
        status.setText("Sign in to SolisCloud: tick the privacy box, solve the check, then tap Log in.");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bar.addView(status, lp);

        Button close = new Button(this);
        close.setText("Close");
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        bar.addView(close);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        web = new WebView(this);
        root.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        MainActivity.fitSystemBars(root);

        final String email = store.solisEmail();
        final String password = store.solisPassword();

        SolisWeb.setUp(web, new SolisWeb.Listener() {
            @Override public void onStations(List<String[]> stations) {
                if (done) return;
                done = true;
                Settings s = store.settings();
                boolean known = false;
                for (String[] st : stations) if (st[0].equals(s.solisStationId)) known = true;
                if (!known) {
                    s.solisStationId = stations.get(0)[0];
                    s.solisStationName = stations.get(0)[1];
                    store.saveSettings(s);
                }
                store.setSolisLoginAtMs(System.currentTimeMillis());
                android.webkit.CookieManager.getInstance().flush();
                Diag.log("Solis", "signed in through the portal; plants on account: " + stations.size());
                store.saveDiag();
                status.setText("Connected to SolisCloud ✓  (" + (s.solisStationName == null ? "plant found" : s.solisStationName) + ")");
                setResult(RESULT_OK);
                main.postDelayed(new Runnable() {
                    @Override public void run() { finish(); }
                }, 1500);
            }

            @Override public void onSnapshot(SourceReading reading) { }

            @Override public void onLoginPage() {
                // The portal moved to its login screen (it does this inside the page, without a reload).
                web.evaluateJavascript(SolisWeb.autofillJs(email, password), null);
            }
        }, new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                // Waits for a password box to appear; does nothing if the session is still valid.
                view.evaluateJavascript(SolisWeb.autofillJs(email, password), null);
            }
        });

        // Opening the plant list first: with a still-valid session the portal goes straight in,
        // otherwise it moves to its own login page.
        web.loadUrl(SolisWeb.LIST_URL);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.stopLoading();
            web.destroy();
        }
        super.onDestroy();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
