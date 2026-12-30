package com.hermes.duel;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import java.io.File;

public class MainActivity extends Activity implements BtLink.Listener {

    private static final int REQ_PERM = 11;
    private static final int REQ_ENABLE = 12;
    private static final int REQ_DISCOVER = 13;

    private static final int C_BG = 0xFF06070D;
    private static final int C_CARD = 0xFF10131F;
    private static final int C_CYAN = 0xFF35F0FF;
    private static final int C_MAGENTA = 0xFFFF3FA4;
    private static final int C_WIDE = 0xFF7CFF6B;
    private static final int C_WALL = 0xFF6EA8FF;
    private static final int C_FREEZE = 0xFFFFD23F;
    private static final int C_DANGER = 0xFFFF5A5A;
    private static final int C_TEXT = 0xFFE8EEFF;
    private static final int C_DIM = 0xFF8A93AD;

    private FrameLayout root;
    private BluetoothAdapter adapter;
    private BtLink link;
    private GameEngine engine;
    private GameView gameView;
    private Sfx sfx;

    private boolean asHost;
    private boolean inGame;
    private boolean scanning;
    private Runnable pendingAction;

    private LinearLayout deviceList;
    private TextView joinStatus;
    private Button scanButton;
    private final Map<String, BluetoothDevice> devices = new LinkedHashMap<>();

    private static final String PREFS = "nd_prefs";
    private SharedPreferences prefs;
    private boolean soundOn = true, vibOn = true;
    private int aiLevel = 1;
    private String lang = S.EN;
    private long pingSentAt = 0;
    private boolean statsRecorded = false;

    private UpdateChecker.Release updateInfo;
    private boolean updateChecking = false;
    private boolean updateChecked = false;

    private final BroadcastReceiver foundReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (d != null) addDeviceRow(d, true);
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)) {
                scanning = false;
                if (scanButton != null) scanButton.setText(S.t("scan_again"));
                if (joinStatus != null) joinStatus.setText(S.t("scan_done"));
            }
        }
    };

    // ------------------------------------------------------------------ lifecycle

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();

        root = new FrameLayout(this);
        root.setBackgroundColor(C_BG);
        setContentView(root);

        sfx = new Sfx();
        sfx.init(this);

        adapter = BluetoothAdapter.getDefaultAdapter();
        engine = new GameEngine();
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        soundOn = prefs.getBoolean("sound", true);
        vibOn = prefs.getBoolean("vibrate", true);
        aiLevel = prefs.getInt("ai", 1);
        lang = prefs.getString("lang", S.EN);
        S.set(lang);
        showMenu();
    }

    private void hideSystemUi() {
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        unregisterReceiverSafely();
        if (gameView != null) gameView.stop();
        if (link != null) link.close();
        if (sfx != null) sfx.release();
    }

    @Override public void onBackPressed() {
        if (inGame) { leaveGame(""); return; }
        if (link != null) { link.close(); link = null; }
        if (root.getChildCount() > 0 && root.getTag() != null && "menu".equals(root.getTag())) {
            super.onBackPressed();
        } else {
            showMenu();
        }
    }

    @Override protected void onPause() {
        super.onPause();
        if (gameView != null) gameView.stop();
    }

    @Override protected void onResume() {
        super.onResume();
        if (gameView != null && inGame) gameView.start();
        if (pendingInstall != null) {
            // Came back from the "install unknown apps" settings screen. Install only if the user
            // actually granted it; otherwise drop the pending install so it cannot fire later from
            // an unrelated resume, and leave a Retry button on the update screen.
            final File f = pendingInstall;
            final String url = pendingInstallUrl;
            pendingInstall = null;
            pendingInstallUrl = null;
            if (!getPackageManager().canRequestPackageInstalls()) {
                if ("update".equals(root.getTag())) {
                    if (updateStatus != null) updateStatus.setText(S.t("update_perm_toast"));
                    if (updateAction != null) {
                        updateAction.setEnabled(true);
                        updateAction.setText(S.t("update_retry"));
                        updateAction.setOnClickListener(v -> installApk(f, url));
                    }
                }
                return;
            }
            installApk(f, url);
        }
    }

    // ------------------------------------------------------------------ ui helpers

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        t.setLineSpacing(dp(2), 1f);
        return t;
    }

    private Button button(String label, int accent, boolean filled) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(16);
        b.setTextColor(filled ? 0xFF05070E : accent);
        b.setAllCaps(false);
        b.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        b.setStateListAnimator(null);

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        if (filled) {
            bg.setColor(accent);
        } else {
            bg.setColor(0x14FFFFFF);
            bg.setStroke(dp(1.5f), accent);
        }
        b.setBackground(bg);
        b.setPadding(dp(18), dp(14), dp(18), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, dp(8));
        b.setLayoutParams(lp);
        return b;
    }

    private LinearLayout column() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutDirection(S.fa() ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(24), dp(28), dp(24), dp(24));
        return col;
    }

    private void setScreen(View v, String tag) {
        root.removeAllViews();
        root.setTag(tag);
        root.addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        hideSystemUi();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ------------------------------------------------------------------ menu

    private void showMenu() {
        updateRunId++;
        unregisterReceiverSafely();
        if (gameView != null) { gameView.stop(); gameView = null; }
        inGame = false;

        FrameLayout wrap = new FrameLayout(this);
        LinearLayout col = column();
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(24), dp(14), dp(24), dp(52));

        // update banner (only when a newer release exists on GitHub)
        if (updateInfo != null && updateInfo.newer) {
            Button upd = button(S.f("update_banner", updateInfo.version), C_WIDE, true);
            upd.setOnClickListener(v -> showUpdateScreen());
            LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ulp.setMargins(0, 0, 0, dp(14));
            upd.setLayoutParams(ulp);
            col.addView(upd);
        }

        TextView title = text("NEON DUEL", 40, C_CYAN, true);
        title.setLetterSpacing(0.18f);
        col.addView(title);

        TextView sub = text(S.t("app_sub"), 16, C_TEXT, false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(6), 0, dp(10));
        sub.setLayoutParams(slp);
        col.addView(sub);

        TextView stats = text(statsLine(), 13, C_DIM, false);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.setMargins(0, 0, 0, dp(24));
        stats.setLayoutParams(stlp);
        col.addView(stats);

        Button host = button(S.t("btn_host"), C_CYAN, true);
        host.setOnClickListener(v -> onHostClicked());
        col.addView(host);

        Button join = button(S.t("btn_join"), C_MAGENTA, false);
        join.setOnClickListener(v -> onJoinClicked());
        col.addView(join);

        Button solo = button(S.f("btn_practice", aiLabel(aiLevel)), C_WIDE, false);
        solo.setOnClickListener(v -> startPractice());
        col.addView(solo);

        Button settings = button(S.t("btn_settings"), C_WALL, false);
        settings.setOnClickListener(v -> showSettings());
        col.addView(settings);

        Button help = button(S.t("btn_help"), C_DIM, false);
        help.setOnClickListener(v -> showHelp());
        col.addView(help);

        TextView foot = text(S.t("footer"), 12, C_DIM, false);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.setMargins(0, dp(18), 0, 0);
        foot.setLayoutParams(flp);
        col.addView(foot);

        wrap.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // version pinned to the very bottom of the first screen
        TextView ver = text(S.f("version_fmt", appVersion(), UpdateChecker.REPO), 12, C_DIM, false);
        FrameLayout.LayoutParams vlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        vlp.setMargins(0, 0, 0, dp(18));
        wrap.addView(ver, vlp);

        setScreen(wrap, "menu");
        checkForUpdate(false);
    }

    // ------------------------------------------------------------------ version + updates

    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private void checkForUpdate(boolean manual) {
        if (updateChecking) return;
        if (updateChecked && !manual) return;
        updateChecking = true;
        if (manual) toast(S.t("checking"));
        UpdateChecker.check(appVersion(), r -> {
            updateChecking = false;
            updateChecked = true;
            boolean hadUpdate = updateInfo != null && updateInfo.newer;
            updateInfo = r;
            boolean hasUpdate = r != null && r.newer;
            if (manual) {
                if (r == null) toast(S.t("no_connection"));
                else if (r.newer) toast(S.f("update_found", r.version));
                else toast(S.f("up_to_date", appVersion()));
            }
            if (hasUpdate != hadUpdate && "menu".equals(root.getTag())) showMenu();
        });
    }

    /** In-app update screen: title, neon progress bar with %, status line, notes, cancel/retry. */
    private void showUpdateScreen() {
        final UpdateChecker.Release info = updateInfo;
        if (info == null) return;

        LinearLayout col = column();
        col.setGravity(Gravity.CENTER);

        col.addView(text(S.f("update_title", info.version), 24, C_CYAN, true));

        updateBar = new NeonProgressView(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(96));
        blp.setMargins(0, dp(26), 0, dp(10));
        updateBar.setLayoutParams(blp);
        col.addView(updateBar);

        updateStatus = text(S.t("update_downloading"), 15, C_TEXT, false);
        col.addView(updateStatus);

        // release notes (first few lines)
        if (info.notes != null && !info.notes.trim().isEmpty()) {
            TextView notesTitle = text(S.t("update_notes"), 14, C_CYAN, true);
            LinearLayout.LayoutParams ntlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ntlp.setMargins(0, dp(26), 0, dp(6));
            notesTitle.setLayoutParams(ntlp);
            col.addView(notesTitle);

            TextView notes = text(info.notes.trim(), 13, C_DIM, false);
            notes.setGravity(Gravity.START);
            notes.setLineSpacing(dp(3), 1f);
            col.addView(notes);
        }

        updateAction = button(S.t("cancel"), C_DIM, false);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.setMargins(0, dp(28), 0, 0);
        updateAction.setLayoutParams(alp);
        updateAction.setOnClickListener(v -> {
            updateRunId++;              // cancel any download in flight
            showMenu();
        });
        col.addView(updateAction);

        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        setScreen(sv, "update");

        if (info.apkUrl == null || info.apkUrl.isEmpty()) {
            toast(S.t("update_no_apk"));
            openUrl(info.pageUrl);
            showMenu();
            return;
        }
        startUpdateDownload(info);
    }

    private NeonProgressView updateBar;
    private TextView updateStatus;
    private Button updateAction;
    private int updateRunId = 0;

    private void startUpdateDownload(final UpdateChecker.Release info) {
        final int run = ++updateRunId;
        if (updateBar != null) updateBar.setProgress(0);
        if (updateStatus != null) updateStatus.setText(S.t("update_downloading"));
        if (updateAction != null) {
            updateAction.setText(S.t("cancel"));
            updateAction.setEnabled(true);
            updateAction.setOnClickListener(v -> {
                updateRunId++;
                showMenu();
            });
        }
        // one file per attempt: a cancelled download still finishing in the background must not
        // overlap with a retry and corrupt the APK
        final String name = "update-" + run + ".apk";
        UpdateChecker.download(this, info.apkUrl, name, info.digest, new UpdateChecker.Progress() {
            @Override public void onProgress(int pct) {
                if (run != updateRunId) return;
                if (updateBar != null) updateBar.setProgress(pct);
                if (updateStatus != null) updateStatus.setText(S.f("update_downloading_pct", pct));
            }

            @Override public void onDone(File file) {
                if (run != updateRunId) return;
                if (!UpdateChecker.verifyApk(MainActivity.this, file)) {
                    file.delete();
                    updateFailed(info, S.t("update_corrupt"));
                    return;
                }
                cleanupOldUpdates(file);
                if (updateBar != null) updateBar.setProgress(100);
                if (updateStatus != null) updateStatus.setText(S.t("update_installing"));
                if (updateAction != null) updateAction.setEnabled(false);
                installApk(file, info.pageUrl);
            }

            @Override public void onError(String message) {
                if (run != updateRunId) return;
                updateFailed(info, message);
            }
        });
    }

    private void updateFailed(final UpdateChecker.Release info, String message) {
        if (updateBar != null) updateBar.setProgress(0);
        if (updateStatus != null) updateStatus.setText(S.f("update_failed", message));
        if (updateAction != null) {
            updateAction.setEnabled(true);
            updateAction.setText(S.t("update_retry"));
            updateAction.setOnClickListener(v -> startUpdateDownload(info));
        }
    }

    /** Removes older downloaded update APKs so only the verified one stays on disk. */
    private void cleanupOldUpdates(File keep) {
        try {
            File dir = getExternalFilesDir(null);
            if (dir == null) return;
            File[] files = dir.listFiles();
            if (files == null) return;
            for (File f : files) {
                if (!f.isFile() || f.equals(keep)) continue;
                String n = f.getName();
                if (n.startsWith("update-") && n.endsWith(".apk") || "update.apk".equals(n)) f.delete();
            }
        } catch (Exception ignored) {}
    }

    private void installApk(File apk, String fallbackUrl) {
        try {
            // Android 8+: the app needs "install unknown apps" permission; ask once, then continue
            // automatically when the user comes back (see onResume)
            if (!getPackageManager().canRequestPackageInstalls()) {
                pendingInstall = apk;
                pendingInstallUrl = fallbackUrl;
                toast(S.t("update_perm_toast"));
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception ignored) {}
                return;
            }
            Uri uri = ApkProvider.uriFor(apk);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            i.setClipData(ClipData.newRawUri("apk", uri));   // some OEM installers only honour the grant on the clip
            startActivity(i);
        } catch (Exception e) {
            toast(S.t("update_manual_install"));
            openUrl(fallbackUrl);
        }
    }

    private File pendingInstall;
    private String pendingInstallUrl;

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            toast(S.t("no_browser"));
        }
    }

    private String aiLabel(int lv) {
        return lv == 0 ? S.t("easy") : (lv == 1 ? S.t("normal") : S.t("hard"));
    }

    private String statsLine() {
        int w = prefs.getInt("wins", 0), l = prefs.getInt("losses", 0);
        int best = prefs.getInt("bestRally", 0), streak = prefs.getInt("streak", 0);
        if (w == 0 && l == 0) return S.t("stats_first");
        return S.f("stats_wl", w, l, best) + (streak >= 2 ? S.f("stats_streak", streak) : "");
    }

    // ------------------------------------------------------------------ settings

    private void showSettings() {
        LinearLayout col = column();
        col.setGravity(Gravity.CENTER_VERTICAL);

        col.addView(text(S.t("settings_title"), 24, C_CYAN, true));

        col.addView(settingRow(S.t("sound"), soundOn, v -> {
            soundOn = v;
            prefs.edit().putBoolean("sound", v).apply();
        }));

        col.addView(settingRow(S.t("vibration"), vibOn, v -> {
            vibOn = v;
            prefs.edit().putBoolean("vibrate", v).apply();
        }));

        // language: English / فارسی (applies immediately)
        TextView ll = text(S.t("language"), 15, C_TEXT, false);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.setMargins(0, dp(18), 0, dp(4));
        ll.setLayoutParams(llp);
        col.addView(ll);

        LinearLayout langRow = new LinearLayout(this);
        langRow.setOrientation(LinearLayout.HORIZONTAL);
        langRow.setLayoutDirection(S.fa() ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        String[] langCodes = {S.EN, S.FA};
        String[] langLabels = {"English", "فارسی"};
        for (int i = 0; i < 2; i++) {
            final String code = langCodes[i];
            Button lb = button(langLabels[i], C_CYAN, lang.equals(code));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(4), dp(4), dp(4), dp(4));
            lb.setLayoutParams(lp);
            lb.setTextSize(15);
            lb.setOnClickListener(v -> {
                lang = code;
                S.set(code);
                prefs.edit().putString("lang", code).apply();
                showSettings();
            });
            langRow.addView(lb);
        }
        col.addView(langRow);

        TextView dl = text(S.t("difficulty"), 15, C_TEXT, false);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.setMargins(0, dp(22), 0, dp(6));
        dl.setLayoutParams(dlp);
        col.addView(dl);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(S.fa() ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        String[] labels = {S.t("easy"), S.t("normal"), S.t("hard")};
        int[] colors = {C_WIDE, C_FREEZE, C_DANGER};
        Button[] btns = new Button[3];
        for (int i = 0; i < 3; i++) {
            final int lv = i;
            Button b = button(labels[i], colors[i], aiLevel == i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(4), dp(4), dp(4), dp(4));
            b.setLayoutParams(lp);
            b.setTextSize(14);
            b.setOnClickListener(v -> {
                aiLevel = lv;
                prefs.edit().putInt("ai", lv).apply();
                showSettings();
            });
            btns[i] = b;
            row.addView(b);
        }
        col.addView(row);

        Button reset = button(S.t("reset_stats"), C_DIM, false);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, dp(28), 0, 0);
        reset.setLayoutParams(rlp);
        reset.setOnClickListener(v -> {
            prefs.edit().putInt("wins", 0).putInt("losses", 0)
                    .putInt("bestRally", 0).putInt("streak", 0).apply();
            toast(S.t("stats_cleared"));
            showSettings();
        });
        col.addView(reset);

        Button check = button(S.t("check_updates"), C_CYAN, false);
        check.setOnClickListener(v -> checkForUpdate(true));
        col.addView(check);

        Button back = button(S.t("back"), C_CYAN, false);
        back.setOnClickListener(v -> showMenu());
        col.addView(back);

        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        setScreen(sv, "settings");
    }

    private interface OnToggle { void on(boolean v); }

    private LinearLayout settingRow(String label, boolean value, OnToggle cb) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(S.fa() ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(14), 0, dp(4));
        row.setLayoutParams(lp);

        TextView t = text(label, 16, C_TEXT, false);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        t.setLayoutParams(tlp);
        t.setGravity(S.fa() ? Gravity.RIGHT : Gravity.LEFT);
        row.addView(t);

        Switch sw = new Switch(this);
        sw.setChecked(value);
        sw.setOnCheckedChangeListener((b, isChecked) -> cb.on(isChecked));
        row.addView(sw);
        return row;
    }

    private void showHelp() {
        LinearLayout col = column();
        col.setGravity(Gravity.CENTER_VERTICAL);

        col.addView(text(S.t("help_title"), 24, C_CYAN, true));

        String[] lines = S.helpLines();
        for (String s : lines) {
            TextView t = text(s, 15, C_TEXT, false);
            t.setGravity(S.fa() ? Gravity.RIGHT : Gravity.LEFT);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(12), 0, 0);
            t.setLayoutParams(lp);
            col.addView(t);
        }

        Button back = button(S.t("back"), C_CYAN, false);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0, dp(30), 0, 0);
        back.setLayoutParams(blp);
        back.setOnClickListener(v -> showMenu());
        col.addView(back);

        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        setScreen(sv, "help");
    }

    // ------------------------------------------------------------------ permissions

    private boolean hasBtPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestBtPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            requestPermissions(new String[]{
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_SCAN}, REQ_PERM);
        } else {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQ_PERM);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERM) return;
        boolean ok = grantResults.length > 0;
        for (int r : grantResults) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
        if (ok) {
            Runnable r = pendingAction;
            pendingAction = null;
            if (r != null) r.run();
        } else {
            toast(S.t("perm_needed"));
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ENABLE) {
            if (resultCode == RESULT_OK) {
                Runnable r = pendingAction;
                pendingAction = null;
                if (r != null) r.run();
            } else {
                toast(S.t("bt_off"));
            }
        }
    }

    // ------------------------------------------------------------------ host flow

    private void onHostClicked() {
        if (adapter == null) { toast(S.t("bt_unsupported")); return; }
        if (!hasBtPermissions()) {
            pendingAction = this::onHostClicked;
            requestBtPermissions();
            return;
        }
        if (!adapter.isEnabled()) {
            pendingAction = this::onHostClicked;
            try {
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE);
            } catch (Exception e) { toast(S.t("turn_on_bt")); }
            return;
        }
        beginHost();
    }

    private void beginHost() {
        asHost = true;
        showHostScreen();
        if (link != null) link.close();
        link = new BtLink();
        link.setListener(this);
        link.host(adapter);
        try {
            Intent d = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
            d.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
            startActivityForResult(d, REQ_DISCOVER);
        } catch (Exception ignored) {}
    }

    private String myName() {
        try {
            String n = adapter.getName();
            return n == null ? S.t("this_phone") : n;
        } catch (SecurityException e) { return S.t("this_phone"); }
    }

    private void showHostScreen() {
        LinearLayout col = column();
        col.setGravity(Gravity.CENTER);

        col.addView(text(S.t("host_title"), 26, C_CYAN, true));

        ProgressBar pb = new ProgressBar(this);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(48), dp(48));
        plp.setMargins(0, dp(28), 0, dp(20));
        pb.setLayoutParams(plp);
        col.addView(pb);

        col.addView(text(S.t("host_waiting"), 20, C_TEXT, true));

        TextView name = text(S.f("host_device", myName()), 15, C_CYAN, false);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.setMargins(0, dp(22), 0, 0);
        name.setLayoutParams(nlp);
        col.addView(name);

        TextView hint = text(S.t("host_hint"), 14, C_DIM, false);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(0, dp(12), 0, 0);
        hint.setLayoutParams(hlp);
        col.addView(hint);

        Button cancel = button(S.t("cancel"), C_MAGENTA, false);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, dp(36), 0, 0);
        cancel.setLayoutParams(clp);
        cancel.setOnClickListener(v -> {
            if (link != null) { link.close(); link = null; }
            showMenu();
        });
        col.addView(cancel);

        setScreen(col, "host");
    }

    // ------------------------------------------------------------------ join flow

    private void onJoinClicked() {
        if (adapter == null) { toast(S.t("bt_unsupported")); return; }
        if (!hasBtPermissions()) {
            pendingAction = this::onJoinClicked;
            requestBtPermissions();
            return;
        }
        if (!adapter.isEnabled()) {
            pendingAction = this::onJoinClicked;
            try {
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE);
            } catch (Exception e) { toast(S.t("turn_on_bt")); }
            return;
        }
        beginJoin();
    }

    private void beginJoin() {
        asHost = false;
        showJoinScreen();
    }

    private void showJoinScreen() {
        devices.clear();
        LinearLayout col = column();
        col.setGravity(Gravity.TOP);

        col.addView(text(S.t("join_title"), 26, C_MAGENTA, true));

        joinStatus = text(S.t("join_pick"), 14, C_DIM, false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(10), 0, dp(10));
        joinStatus.setLayoutParams(slp);
        col.addView(joinStatus);

        deviceList = new LinearLayout(this);
        deviceList.setOrientation(LinearLayout.VERTICAL);
        deviceList.setLayoutDirection(S.fa() ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        col.addView(deviceList);

        scanButton = button(S.t("scan"), C_CYAN, false);
        scanButton.setOnClickListener(v -> startScan());
        col.addView(scanButton);

        Button back = button(S.t("back"), C_DIM, false);
        back.setOnClickListener(v -> showMenu());
        col.addView(back);

        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        setScreen(sv, "join");

        // paired devices first
        try {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded != null) for (BluetoothDevice d : bonded) addDeviceRow(d, false);
        } catch (SecurityException ignored) {}

        registerReceiverSafely();
        startScan();
    }

    private void startScan() {
        if (adapter == null) return;
        try {
            if (adapter.isDiscovering()) adapter.cancelDiscovery();
            boolean started = adapter.startDiscovery();
            scanning = started;
            if (scanButton != null) scanButton.setText(started ? S.t("scanning") : S.t("scan"));
            if (joinStatus != null) {
                joinStatus.setText(started ? S.t("scan_started") : S.t("scan_failed"));
            }
        } catch (SecurityException e) {
            toast(S.t("bt_scan_perm"));
        }
    }

    private void addDeviceRow(BluetoothDevice d, boolean fromScan) {
        String key;
        String name;
        try {
            key = d.getAddress();
            name = d.getName();
        } catch (SecurityException e) {
            return;
        }
        if (key == null || devices.containsKey(key)) return;
        devices.put(key, d);
        if (deviceList == null) return;
        if (name == null || name.trim().isEmpty()) name = S.t("unknown_device");

        TextView row = new TextView(this);
        row.setText(name + (fromScan ? S.t("found_tag") : S.t("bonded_tag")) + "\n" + key);
        row.setTextSize(15);
        row.setTextColor(C_TEXT);
        row.setGravity(S.fa() ? Gravity.RIGHT : Gravity.LEFT);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(C_CARD);
        bg.setStroke(dp(1f), 0x33FF3FA4);
        row.setBackground(bg);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        row.setLayoutParams(lp);

        row.setOnClickListener(v -> connectTo(d));
        deviceList.addView(row);
    }

    private void connectTo(BluetoothDevice d) {
        try { if (adapter.isDiscovering()) adapter.cancelDiscovery(); } catch (Exception ignored) {}
        unregisterReceiverSafely();
        if (joinStatus != null) joinStatus.setText(S.t("connecting"));
        if (link != null) link.close();
        link = new BtLink();
        link.setListener(this);
        link.connect(d);
    }

    private void registerReceiverSafely() {
        try {
            IntentFilter f = new IntentFilter();
            f.addAction(BluetoothDevice.ACTION_FOUND);
            f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
            registerReceiver(foundReceiver, f);
        } catch (Exception ignored) {}
    }

    private void unregisterReceiverSafely() {
        try { unregisterReceiver(foundReceiver); } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------------ link callbacks

    @Override public void onConnected(String peerName) {
        toast(S.f("connected", peerName));
        if (link != null) link.sendReliable(Protocol.HELLO);
        startGame(asHost);
    }

    @Override public void onLine(String line) {
        if (line.startsWith("P,")) {
            // ping: host echoes it straight back; the guest compares the payload (its own clock)
            // against now to get the round-trip latency
            if (asHost) {
                if (link != null) link.send(line);
            } else {
                try {
                    long sent = Protocol.decodePing(line);
                    int rtt = (int) Math.max(0, System.currentTimeMillis() - sent);
                    if (rtt < 5000 && gameView != null) gameView.setLatency(rtt);
                } catch (Exception ignored) {}
            }
            return;
        }
        if (line.startsWith("HELLO")) {
            String v = line.trim().substring(5).trim();
            if (!Protocol.VERSION.equals(v)) {
                toast(S.f("version_mismatch", v, Protocol.VERSION));
                leaveGame(S.t("version_mismatch_stop"));
            }
            return;
        }
        if (!inGame || gameView == null) return;
        if (line.startsWith("S,")) {
            Protocol.applyState(engine, line);
            gameView.setGuestWaiting(false);
        } else if (line.startsWith("I,")) {
            // guest input drives the GUEST paddle (pg / targetG), never the host's own paddle
            try {
                float x = Protocol.decodeInput(line);
                float half = engine.paddleW(false) / 2f;
                engine.targetG = GameEngine.clamp(x, half, GameEngine.W - half);
                engine.chargeG = GameEngine.clamp(Protocol.decodeInputCharge(line), 0f, 1f);
            } catch (Exception ignored) {}
        } else if (Protocol.REMATCH.equals(line.trim())) {
            engine.reset();
            statsRecorded = false;
            gameView.setGuestWaiting(false);
        }
    }

    public void onMatchEnd(boolean won, int maxRally) {
        if (statsRecorded) return;
        statsRecorded = true;
        int w = prefs.getInt("wins", 0), l = prefs.getInt("losses", 0);
        int best = Math.max(prefs.getInt("bestRally", 0), maxRally);
        int streak = won ? prefs.getInt("streak", 0) + 1 : 0;
        prefs.edit()
                .putInt("wins", w + (won ? 1 : 0))
                .putInt("losses", l + (won ? 0 : 1))
                .putInt("bestRally", best)
                .putInt("streak", streak)
                .apply();
    }

    @Override public void onDisconnected(String reason) {
        if (inGame) {
            leaveGame(reason);
        } else {
            toast(reason);
            if (link != null) { link.close(); link = null; }
            if (root.getTag() == null || !"menu".equals(root.getTag())) showMenu();
        }
    }

    // ------------------------------------------------------------------ game

    private void startGame(boolean host) {
        unregisterReceiverSafely();
        if (gameView != null) gameView.stop();
        engine = new GameEngine();
        engine.reset();
        inGame = true;
        statsRecorded = false;
        gameView = new GameView(this, engine, host, link, sfx, config(false));
        gameView.setOnExit(new GameView.Host() {
            @Override public void onExitRequested() { leaveGame(""); }
            @Override public void onMatchEnd(boolean won, int maxRally) { MainActivity.this.onMatchEnd(won, maxRally); }
        });
        setScreen(gameView, "game");
        gameView.start();
    }

    private void startPractice() {
        unregisterReceiverSafely();
        if (gameView != null) gameView.stop();
        if (link != null) { link.close(); link = null; }
        engine = new GameEngine();
        engine.reset();
        inGame = true;
        statsRecorded = false;
        gameView = new GameView(this, engine, true, null, sfx, config(true));
        gameView.setOnExit(new GameView.Host() {
            @Override public void onExitRequested() { leaveGame(""); }
            @Override public void onMatchEnd(boolean won, int maxRally) { MainActivity.this.onMatchEnd(won, maxRally); }
        });
        setScreen(gameView, "game");
        gameView.start();
    }

    private GameView.Config config(boolean practice) {
        GameView.Config c = new GameView.Config();
        c.practice = practice;
        c.sound = soundOn;
        c.vibrate = vibOn;
        c.aiLevel = aiLevel;
        return c;
    }

    private void leaveGame(String reason) {
        if (gameView != null) { gameView.stop(); gameView = null; }
        inGame = false;
        if (link != null) { link.close(); link = null; }
        if (reason != null && !reason.isEmpty()) toast(reason);
        showMenu();
    }
}
