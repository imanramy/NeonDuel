package com.hermes.duel;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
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
                if (scanButton != null) scanButton.setText("جستجوی مجدد");
                if (joinStatus != null) joinStatus.setText("جستجو تمام شد. دستگاه‌های بالا را ببینید.");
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
        if (pendingInstall != null && getPackageManager().canRequestPackageInstalls()) {
            File f = pendingInstall;
            String url = pendingInstallUrl;
            pendingInstall = null;
            pendingInstallUrl = null;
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
        col.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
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
        unregisterReceiverSafely();
        if (gameView != null) { gameView.stop(); gameView = null; }
        inGame = false;

        FrameLayout wrap = new FrameLayout(this);
        LinearLayout col = column();
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(24), dp(14), dp(24), dp(52));

        // update banner (only when a newer release exists on GitHub)
        if (updateInfo != null && updateInfo.newer) {
            Button upd = button("نسخه " + updateInfo.version + " موجود است — به‌روزرسانی", C_WIDE, true);
            upd.setOnClickListener(v -> startUpdate(upd));
            LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ulp.setMargins(0, 0, 0, dp(14));
            upd.setLayoutParams(ulp);
            col.addView(upd);
        }

        TextView title = text("NEON DUEL", 40, C_CYAN, true);
        title.setLetterSpacing(0.18f);
        col.addView(title);

        TextView sub = text("دوئل نئونی دو نفره روی بلوتوث", 16, C_TEXT, false);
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

        Button host = button("میزبانی بازی", C_CYAN, true);
        host.setOnClickListener(v -> onHostClicked());
        col.addView(host);

        Button join = button("پیوستن به بازی", C_MAGENTA, false);
        join.setOnClickListener(v -> onJoinClicked());
        col.addView(join);

        Button solo = button("تمرین با کامپیوتر (سختی: " + aiLabel(aiLevel) + ")", C_WIDE, false);
        solo.setOnClickListener(v -> startPractice());
        col.addView(solo);

        Button settings = button("تنظیمات", C_WALL, false);
        settings.setOnClickListener(v -> showSettings());
        col.addView(settings);

        Button help = button("راهنما", C_DIM, false);
        help.setOnClickListener(v -> showHelp());
        col.addView(help);

        TextView foot = text("بدون اینترنت  •  بدون سرور  •  مستقیم بین دو گوشی", 12, C_DIM, false);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.setMargins(0, dp(18), 0, 0);
        foot.setLayoutParams(flp);
        col.addView(foot);

        wrap.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // version pinned to the very bottom of the first screen
        TextView ver = text("نسخه " + appVersion() + "  •  github.com/" + UpdateChecker.REPO, 12, C_DIM, false);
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
        if (manual) toast("در حال بررسی به‌روزرسانی...");
        UpdateChecker.check(appVersion(), r -> {
            updateChecking = false;
            updateChecked = true;
            boolean hadUpdate = updateInfo != null && updateInfo.newer;
            updateInfo = r;
            boolean hasUpdate = r != null && r.newer;
            if (manual) {
                if (r == null) toast("اتصال به GitHub برقرار نشد");
                else if (r.newer) toast("نسخه " + r.version + " موجود است");
                else toast("برنامه به‌روز است (نسخه " + appVersion() + ")");
            }
            if (hasUpdate != hadUpdate && "menu".equals(root.getTag())) showMenu();
        });
    }

    private void startUpdate(final Button b) {
        final UpdateChecker.Release info = updateInfo;
        if (info == null) return;
        if (info.apkUrl == null || info.apkUrl.isEmpty()) {
            openUrl(info.pageUrl);
            return;
        }
        b.setEnabled(false);
        b.setText("در حال دانلود... ۰٪");
        UpdateChecker.download(this, info.apkUrl, "update.apk", new UpdateChecker.Progress() {
            @Override public void onProgress(int pct) {
                b.setText("در حال دانلود... " + pct + "٪");
            }

            @Override public void onDone(File file) {
                b.setText("در حال نصب...");
                installApk(file, info.pageUrl);
            }

            @Override public void onError(String message) {
                b.setEnabled(true);
                b.setText("تلاش مجدد برای به‌روزرسانی");
                toast("دانلود ناموفق: " + message);
            }
        });
    }

    private void installApk(File apk, String fallbackUrl) {
        try {
            // Android 8+: the app needs "install unknown apps" permission; ask once, then continue
            // automatically when the user comes back (see onResume)
            if (!getPackageManager().canRequestPackageInstalls()) {
                pendingInstall = apk;
                pendingInstallUrl = fallbackUrl;
                toast("برای نصب به‌روزرسانی، «نصب برنامه‌های ناشناس» را برای Neon Duel روشن کنید");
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
            startActivity(i);
        } catch (Exception e) {
            toast("نصب خودکار ممکن نشد؛ صفحه انتشار باز می‌شود");
            openUrl(fallbackUrl);
        }
    }

    private File pendingInstall;
    private String pendingInstallUrl;

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            toast("مرورگر پیدا نشد");
        }
    }

    private String aiLabel(int lv) {
        return lv == 0 ? "آسان" : (lv == 1 ? "متوسط" : "سخت");
    }

    private String statsLine() {
        int w = prefs.getInt("wins", 0), l = prefs.getInt("losses", 0);
        int best = prefs.getInt("bestRally", 0), streak = prefs.getInt("streak", 0);
        if (w == 0 && l == 0) return "اولین بازی‌ات را شروع کن!";
        return "برد " + w + "  •  باخت " + l + "  •  بهترین رالی " + best
                + (streak >= 2 ? "  •  " + streak + " برد پیاپی" : "");
    }

    // ------------------------------------------------------------------ settings

    private void showSettings() {
        LinearLayout col = column();
        col.setGravity(Gravity.CENTER_VERTICAL);

        col.addView(text("تنظیمات", 24, C_CYAN, true));

        col.addView(settingRow("صدا", soundOn, v -> {
            soundOn = v;
            prefs.edit().putBoolean("sound", v).apply();
        }));

        col.addView(settingRow("لرزش", vibOn, v -> {
            vibOn = v;
            prefs.edit().putBoolean("vibrate", v).apply();
        }));

        TextView dl = text("سختی حریف کامپیوتری", 15, C_TEXT, false);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.setMargins(0, dp(22), 0, dp(6));
        dl.setLayoutParams(dlp);
        col.addView(dl);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        String[] labels = {"آسان", "متوسط", "سخت"};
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

        Button reset = button("صفر کردن آمار", C_DIM, false);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, dp(28), 0, 0);
        reset.setLayoutParams(rlp);
        reset.setOnClickListener(v -> {
            prefs.edit().putInt("wins", 0).putInt("losses", 0)
                    .putInt("bestRally", 0).putInt("streak", 0).apply();
            toast("آمار پاک شد");
            showSettings();
        });
        col.addView(reset);

        Button check = button("بررسی به‌روزرسانی", C_CYAN, false);
        check.setOnClickListener(v -> checkForUpdate(true));
        col.addView(check);

        Button back = button("بازگشت", C_CYAN, false);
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
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(14), 0, dp(4));
        row.setLayoutParams(lp);

        TextView t = text(label, 16, C_TEXT, false);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        t.setLayoutParams(tlp);
        t.setGravity(Gravity.RIGHT);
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

        col.addView(text("راهنمای بازی", 24, C_CYAN, true));

        String[] lines = {
                "۱. بلوتوث هر دو گوشی را روشن کنید.",
                "۲. گوشی اول: «میزبانی بازی» را بزنید.",
                "۳. گوشی دوم: «پیوستن به بازی» را بزنید و گوشی اول را انتخاب کنید.",
                "۴. هر بازیکن پدال خودش را با کشیدن انگشت روی صفحه حرکت می‌دهد.",
                "۵. توپ را از دست نده؛ هر کس زودتر ۷ امتیاز بگیرد برنده است.",
                "۶. توپ را با لبه پدال بزن تا زاویه تندتر و چرخش بگیرد.",
                "۷. مکعب‌ها را با توپ بگیر (برای کسی که آخرین ضربه را زده فعال می‌شوند):",
                "   • سبز: پدال ۷ ثانیه ۴۵٪ پهن‌تر",
                "   • زرد: پدال حریف ۳٫۵ ثانیه منجمد",
                "   • آبی: سپر دیواری ۶ ثانیه جلوی دروازه‌ات؛ توپ را برمی‌گرداند و می‌توانی دورش را بزنی",
                "   • بنفش: توپ ۴٫۵ ثانیه کند می‌شود و کنترل رالی آسان‌تر است",
                "۸. شارژ و اسمش: انگشت را ثابت نگه دار تا نوار شارژ طلایی شود، بعد ضربه بزن؛ ضربه «اسمش» سریع‌تر و سخت‌تر برمی‌گردد. شارژ حریف را هم می‌بینی!",
                "۹. اوردرایو: اگر رالی به ۸ برسد، سپر مرکزی وارد میدان می‌شود و زمین قرمز می‌شود.",
                "۱۰. سری بهترین از ۳: هر برد یک امتیاز سری است؛ با ۲ برد برنده سری می‌شوی.",
                "۱۱. دکمه «خروج» پایین صفحه شما را به منو برمی‌گرداند.",
                "۱۲. اگر ارتباط قطع شد، دوباره از منو وصل شوید."
        };
        for (String s : lines) {
            TextView t = text(s, 15, C_TEXT, false);
            t.setGravity(Gravity.RIGHT);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(12), 0, 0);
            t.setLayoutParams(lp);
            col.addView(t);
        }

        Button back = button("بازگشت", C_CYAN, false);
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
            toast("برای اتصال بلوتوث، مجوز «دستگاه‌های نزدیک» لازم است.");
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
                toast("بلوتوث خاموش است.");
            }
        }
    }

    // ------------------------------------------------------------------ host flow

    private void onHostClicked() {
        if (adapter == null) { toast("این گوشی از بلوتوث پشتیبانی نمی‌کند."); return; }
        if (!hasBtPermissions()) {
            pendingAction = this::onHostClicked;
            requestBtPermissions();
            return;
        }
        if (!adapter.isEnabled()) {
            pendingAction = this::onHostClicked;
            try {
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE);
            } catch (Exception e) { toast("بلوتوث را روشن کنید."); }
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
            return n == null ? "این گوشی" : n;
        } catch (SecurityException e) { return "این گوشی"; }
    }

    private void showHostScreen() {
        LinearLayout col = column();
        col.setGravity(Gravity.CENTER);

        col.addView(text("میزبانی بازی", 26, C_CYAN, true));

        ProgressBar pb = new ProgressBar(this);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(48), dp(48));
        plp.setMargins(0, dp(28), 0, dp(20));
        pb.setLayoutParams(plp);
        col.addView(pb);

        col.addView(text("در انتظار بازیکن دوم...", 20, C_TEXT, true));

        TextView name = text("نام این دستگاه:  " + myName(), 15, C_CYAN, false);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.setMargins(0, dp(22), 0, 0);
        name.setLayoutParams(nlp);
        col.addView(name);

        TextView hint = text("این گوشی تا ۵ دقیقه برای گوشی‌های اطراف قابل شناسایی است.\n"
                + "روی گوشی دوم «پیوستن به بازی» را بزنید و همین نام را انتخاب کنید.", 14, C_DIM, false);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(0, dp(12), 0, 0);
        hint.setLayoutParams(hlp);
        col.addView(hint);

        Button cancel = button("لغو", C_MAGENTA, false);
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
        if (adapter == null) { toast("این گوشی از بلوتوث پشتیبانی نمی‌کند."); return; }
        if (!hasBtPermissions()) {
            pendingAction = this::onJoinClicked;
            requestBtPermissions();
            return;
        }
        if (!adapter.isEnabled()) {
            pendingAction = this::onJoinClicked;
            try {
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE);
            } catch (Exception e) { toast("بلوتوث را روشن کنید."); }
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

        col.addView(text("پیوستن به بازی", 26, C_MAGENTA, true));

        joinStatus = text("یکی از دستگاه‌های زیر را انتخاب کنید:", 14, C_DIM, false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(10), 0, dp(10));
        joinStatus.setLayoutParams(slp);
        col.addView(joinStatus);

        deviceList = new LinearLayout(this);
        deviceList.setOrientation(LinearLayout.VERTICAL);
        deviceList.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        col.addView(deviceList);

        scanButton = button("جستجوی دستگاه جدید", C_CYAN, false);
        scanButton.setOnClickListener(v -> startScan());
        col.addView(scanButton);

        Button back = button("بازگشت", C_DIM, false);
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
            if (scanButton != null) scanButton.setText(started ? "در حال جستجو..." : "جستجوی دستگاه جدید");
            if (joinStatus != null) {
                joinStatus.setText(started
                        ? "در حال جستجو... گوشی میزبان را در حالت «میزبانی» قرار دهید."
                        : "جستجو ممکن نشد. مجوزها را بررسی کنید.");
            }
        } catch (SecurityException e) {
            toast("مجوز جستجوی بلوتوث داده نشده است.");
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
        if (name == null || name.trim().isEmpty()) name = "دستگاه ناشناس";

        TextView row = new TextView(this);
        row.setText(name + (fromScan ? "  •  یافت شد" : "  •  جفت‌شده") + "\n" + key);
        row.setTextSize(15);
        row.setTextColor(C_TEXT);
        row.setGravity(Gravity.RIGHT);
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
        if (joinStatus != null) joinStatus.setText("در حال اتصال...");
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
        toast("متصل شد: " + peerName);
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
                toast("نسخه بازی دو گوشی یکی نیست (" + v + " / " + Protocol.VERSION + ")");
                leaveGame("نسخه هر دو گوشی باید یکی باشد");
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
