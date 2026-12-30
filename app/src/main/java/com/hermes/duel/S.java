package com.hermes.duel;

import java.util.HashMap;

/**
 * All user-facing text in English and Persian. English is the default; the language is chosen in
 * Settings and stored in SharedPreferences. Pure Java so the JVM tests can check that both
 * languages define every key.
 */
public final class S {

    public static final String EN = "en", FA = "fa";

    private static String lang = EN;
    private static final HashMap<String, String> TABLE_EN = new HashMap<>();
    private static final HashMap<String, String> TABLE_FA = new HashMap<>();

    private S() {}

    /** {key, english, persian} — every row must define all three. */
    private static final String[][] ROWS = {
            {"app_sub", "Neon two-player duel over Bluetooth", "دوئل نئونی دو نفره روی بلوتوث"},
            {"footer", "No internet  •  No server  •  Phone to phone", "بدون اینترنت  •  بدون سرور  •  مستقیم بین دو گوشی"},
            {"version_fmt", "Version %s  •  github.com/%s", "نسخه %s  •  github.com/%s"},
            {"stats_first", "Start your first match!", "اولین بازی‌ات را شروع کن!"},
            {"stats_wl", "Wins %d  •  Losses %d  •  Best rally %d", "برد %d  •  باخت %d  •  بهترین رالی %d"},
            {"stats_streak", "  •  %d win streak", "  •  %d برد پیاپی"},

            {"btn_host", "Host game", "میزبانی بازی"},
            {"btn_join", "Join game", "پیوستن به بازی"},
            {"btn_practice", "Practice vs AI (Difficulty: %s)", "تمرین با کامپیوتر (سختی: %s)"},
            {"btn_settings", "Settings", "تنظیمات"},
            {"btn_help", "Help", "راهنما"},
            {"back", "Back", "بازگشت"},
            {"cancel", "Cancel", "لغو"},
            {"exit_confirm_title", "Leave the match?", "از مسابقه خارج می‌شوی؟"},
            {"exit_confirm_msg", "The current match will be lost.", "مسابقه فعلی از بین می‌رود."},
            {"exit_confirm_btn", "Leave", "خروج"},
            {"continue_btn", "Keep playing", "ادامه بازی"},

            {"settings_title", "Settings", "تنظیمات"},
            {"sound", "Sound", "صدا"},
            {"vibration", "Vibration", "لرزش"},
            {"reduce_motion", "Reduce shake & flash", "کاهش لرزش و چشمک"},
            {"language", "Language", "زبان"},
            {"difficulty", "Computer difficulty", "سختی حریف کامپیوتری"},
            {"easy", "Easy", "آسان"},
            {"normal", "Normal", "متوسط"},
            {"hard", "Hard", "سخت"},
            {"reset_stats", "Reset stats", "صفر کردن آمار"},
            {"stats_cleared", "Stats cleared", "آمار پاک شد"},
            {"stats_practice_fmt", "Practice  •  Wins %d  •  Losses %d  •  Best rally %d", "تمرین  •  برد %d  •  باخت %d  •  بهترین رالی %d"},
            {"check_updates", "Check for updates", "بررسی به‌روزرسانی"},
            {"checking", "Checking for updates...", "در حال بررسی به‌روزرسانی..."},
            {"no_connection", "Could not reach GitHub", "اتصال به GitHub برقرار نشد"},
            {"up_to_date", "You are up to date (version %s)", "برنامه به‌روز است (نسخه %s)"},
            {"update_found", "Version %s is available", "نسخه %s موجود است"},

            {"help_title", "How to play", "راهنمای بازی"},
            {"help_1", "1. Turn on Bluetooth on both phones.", "۱. بلوتوث هر دو گوشی را روشن کنید."},
            {"help_2", "2. Phone one: tap “Host game”.", "۲. گوشی اول: «میزبانی بازی» را بزنید."},
            {"help_3", "3. Phone two: tap “Join game” and pick phone one.", "۳. گوشی دوم: «پیوستن به بازی» را بزنید و گوشی اول را انتخاب کنید."},
            {"help_4", "4. Each player moves their paddle by dragging a finger.", "۴. هر بازیکن پدال خودش را با کشیدن انگشت روی صفحه حرکت می‌دهد."},
            {"help_5", "5. Don’t drop the ball; first to 7 points wins the match.", "۵. توپ را از دست نده؛ هر کس زودتر ۷ امتیاز بگیرد برنده است."},
            {"help_6", "6. Hit with the paddle edge for sharper angles and spin.", "۶. توپ را با لبه پدال بزن تا زاویه تندتر و چرخش بگیرد."},
            {"help_7", "7. Collect glowing rings with the ball (they activate for whoever hit last):", "۷. حلقه‌های نورانی را با توپ بگیر (برای کسی که آخرین ضربه را زده فعال می‌شوند):"},
            {"help_8", "   • Green: paddle 45% wider for 7s", "   • سبز: پدال ۷ ثانیه ۴۵٪ پهن‌تر"},
            {"help_9", "   • Yellow: opponent paddle frozen for 3.5s", "   • زرد: پدال حریف ۳٫۵ ثانیه منجمد"},
            {"help_10", "   • Blue: 6s wall shield in front of your goal (go around it)", "   • آبی: سپر دیواری ۶ ثانیه جلوی دروازه‌ات؛ توپ را برمی‌گرداند و می‌توانی دورش را بزنی"},
            {"help_11", "   • Purple: ball slowed to 55% for 4.5s", "   • بنفش: توپ ۴٫۵ ثانیه کند می‌شود و کنترل رالی آسان‌تر است"},
            {"help_12", "8. Charge & smash: hold your finger still until the charge bar turns gold, then hit — a smash returns the ball faster and harder. You can see the opponent’s charge too!", "۸. شارژ و اسمش: انگشت را ثابت نگه دار تا نوار شارژ طلایی شود، بعد ضربه بزن؛ ضربه «اسمش» سریع‌تر و سخت‌تر برمی‌گردد. شارژ حریف را هم می‌بینی!"},
            {"help_13", "9. Overdrive: when a rally reaches 8, a centre bumper enters the arena and the court turns red.", "۹. اوردرایو: اگر رالی به ۸ برسد، سپر مرکزی وارد میدان می‌شود و زمین قرمز می‌شود."},
            {"help_14", "10. Best-of-3 series: every match win is a series point; win 2 to take the series.", "۱۰. سری بهترین از ۳: هر برد یک امتیاز سری است؛ با ۲ برد برنده سری می‌شوی."},
            {"help_15", "11. The Exit button at the bottom returns to the menu.", "۱۱. دکمه «خروج» پایین صفحه شما را به منو برمی‌گرداند."},
            {"help_16", "12. If the connection drops, reconnect from the menu.", "۱۲. اگر ارتباط قطع شد، دوباره از منو وصل شوید."},

            {"host_title", "Hosting game", "میزبانی بازی"},
            {"host_waiting", "Waiting for second player...", "در انتظار بازیکن دوم..."},
            {"host_device", "Device name:  %s", "نام این دستگاه:  %s"},
            {"host_hint", "This phone stays discoverable for 5 minutes.\nOn the second phone tap “Join game” and pick this name.", "این گوشی تا ۵ دقیقه برای گوشی‌های اطراف قابل شناسایی است.\nروی گوشی دوم «پیوستن به بازی» را بزنید و همین نام را انتخاب کنید."},
            {"discover_again", "Make discoverable again", "دوباره قابل شناسایی شو"},
            {"discover_failed", "Could not make this phone discoverable", "قابل شناسایی کردن این گوشی ممکن نشد"},
            {"discover_expired", "This phone is no longer discoverable. Tap below so the other phone can find it again.", "این گوشی دیگر قابل شناسایی نیست. برای پیدا شدن دوباره دکمه زیر را بزنید."},
            {"this_phone", "This phone", "این گوشی"},

            {"join_title", "Join game", "پیوستن به بازی"},
            {"join_pick", "Pick one of the devices below:", "یکی از دستگاه‌های زیر را انتخاب کنید:"},
            {"scan", "Scan for devices", "جستجوی دستگاه جدید"},
            {"scanning", "Scanning...", "در حال جستجو..."},
            {"scan_started", "Scanning... put the other phone in “Host game” mode.", "در حال جستجو... گوشی میزبان را در حالت «میزبانی» قرار دهید."},
            {"scan_failed", "Scan failed. Check permissions.", "جستجو ممکن نشد. مجوزها را بررسی کنید."},
            {"scan_done", "Scan finished. See the devices above.", "جستجو تمام شد. دستگاه‌های بالا را ببینید."},
            {"scan_again", "Scan again", "جستجوی مجدد"},
            {"connecting", "Connecting...", "در حال اتصال..."},
            {"bonded_tag", "  •  paired", "  •  جفت‌شده"},
            {"found_tag", "  •  found", "  •  یافت شد"},
            {"unknown_device", "Unknown device", "دستگاه ناشناس"},
            {"perm_needed", "Nearby-devices permission is required for Bluetooth.", "برای اتصال بلوتوث، مجوز «دستگاه‌های نزدیک» لازم است."},
            {"bt_unsupported", "This phone has no Bluetooth.", "این گوشی از بلوتوث پشتیبانی نمی‌کند."},
            {"bt_off", "Bluetooth is off.", "بلوتوث خاموش است."},
            {"turn_on_bt", "Turn Bluetooth on.", "بلوتوث را روشن کنید."},
            {"bt_scan_perm", "Bluetooth scan permission is not granted.", "مجوز جستجوی بلوتوث داده نشده است."},
            {"connected", "Connected: %s", "متصل شد: %s"},
            {"player", "Player", "بازیکن"},
            {"version_mismatch", "Phones run different versions (%s / %s)", "نسخه بازی دو گوشی یکی نیست (%s / %s)"},
            {"version_mismatch_stop", "Both phones must have the same version", "نسخه هر دو گوشی باید یکی باشد"},
            {"bt_connect_failed", "Could not connect. Make sure the other phone is hosting.", "اتصال برقرار نشد. مطمئن شوید طرف مقابل در حالت میزبانی است."},
            {"bt_host_failed", "Connection failed: %s", "اتصال برقرار نشد: %s"},
            {"bt_disconnected", "Connection lost", "ارتباط قطع شد"},
            {"bt_send_failed", "Sending failed", "ارسال پیام ناموفق بود"},
            {"perm_denied_forever", "Nearby-devices permission was denied. Open app settings and allow it.", "مجوز «دستگاه‌های نزدیک» رد شده است. تنظیمات برنامه را باز کنید و آن را بدهید."},
            {"open_settings", "Open app settings", "باز کردن تنظیمات برنامه"},
            {"location_off", "Turn on Location (GPS) to scan for phones on Android 11 and older.", "برای جستجوی گوشی در اندروید ۱۱ و پایین‌تر، مکان (GPS) را روشن کنید."},
            {"open_location", "Open location settings", "باز کردن تنظیمات مکان"},
            {"pause_peer", "The other phone paused the game", "گوشی مقابل بازی را متوقف کرد"},
            {"pause_silent", "Connection problem — waiting for the other phone...", "مشکل ارتباط — در انتظار گوشی مقابل..."},
            {"resume_in", "Resuming in %d...", "شروع دوباره تا %d..."},
            {"paused", "Paused", "متوقف"},
            {"bluetooth_resume_needed", "Connection lost — reconnect from the menu.", "ارتباط قطع شد — از منو دوباره وصل شوید."},

            {"update_banner", "Version %s available — Update", "نسخه %s موجود است — به‌روزرسانی"},
            {"update_title", "Updating to version %s", "به‌روزرسانی به نسخه %s"},
            {"update_notes", "What’s new", "تازه‌ها"},
            {"update_downloading", "Downloading update...", "در حال دانلود به‌روزرسانی..."},
            {"update_downloading_pct", "Downloading… %d%%", "در حال دانلود… %d٪"},
            {"update_installing", "Download complete — opening the installer...", "دانلود کامل شد — در حال باز کردن نصب‌کننده..."},
            {"update_retry", "Retry update", "تلاش مجدد برای به‌روزرسانی"},
            {"update_failed", "Download failed: %s", "دانلود ناموفق: %s"},
            {"update_corrupt", "Downloaded file failed security check", "فایل دانلودشده بررسی امنیتی را رد کرد"},
            {"update_no_digest", "Release has no checksum — opening the release page", "برای این ریلیز چک‌سام نیست — صفحه انتشار باز می‌شود"},
            {"update_error_generic", "Download error", "خطای دانلود"},
            {"update_no_apk", "No APK attached — opening the release page", "فایل APK در ریلیز نیست — صفحه انتشار باز می‌شود"},
            {"update_perm_toast", "To install, allow “Install unknown apps” for Neon Duel", "برای نصب به‌روزرسانی، «نصب برنامه‌های ناشناس» را برای Neon Duel روشن کنید"},
            {"update_manual_install", "Install failed — opening the release page", "نصب خودکار ممکن نشد؛ صفحه انتشار باز می‌شود"},
            {"no_browser", "No browser found", "مرورگر پیدا نشد"},

            {"g_you", "YOU", "شما"},
            {"g_opp", "RIVAL", "حریف"},
            {"g_to_points", "To %d points", "تا %d امتیاز"},
            {"g_series", "Series %d - %d", "سری %d - %d"},
            {"g_rally", "Rally %d", "رالی %d"},
            {"g_latency", "Latency %dms", "تأخیر %dms"},
            {"g_exit", "Exit", "خروج"},
            {"g_ready", "Ready!", "آماده!"},
            {"g_smash", "SMASH!", "اسمش!"},
            {"g_overdrive", "OVERDRIVE!", "اوردرایو!"},
            {"g_go", "GO!", "برو!"},
            {"g_matchpoint", "MATCH POINT", "مچ‌پوینت"},
            {"g_win", "You win!", "بردی!"},
            {"g_lose", "You lose", "باختی!"},
            {"g_best_rally", "Best rally: %d", "بهترین رالی: %d"},
            {"g_tap_replay", "Tap to play again", "برای بازی مجدد ضربه بزنید"},
            {"g_tap_request", "Tap to request a rematch", "برای درخواست بازی مجدد ضربه بزنید"},
            {"g_waiting_host", "Waiting for host...", "در انتظار میزبان..."},
            {"g_series_win", "Series winner! 🏆", "برنده سری! 🏆"},
            {"g_series_lost", "Series lost", "سری را واگذار کردی"},
    };

    static {
        for (String[] r : ROWS) {
            TABLE_EN.put(r[0], r[1]);
            TABLE_FA.put(r[0], r[2]);
        }
    }

    public static void set(String code) {
        lang = FA.equals(code) ? FA : EN;
    }

    public static String code() { return lang; }

    public static boolean fa() { return FA.equals(lang); }

    public static String t(String key) {
        String v = (FA.equals(lang) ? TABLE_FA : TABLE_EN).get(key);
        if (v == null) v = TABLE_EN.get(key);
        return v == null ? key : v;
    }

    public static String f(String key, Object... args) {
        return String.format(t(key), args);
    }

    /** Help screen lines, in order. */
    public static String[] helpLines() {
        return new String[]{
                t("help_1"), t("help_2"), t("help_3"), t("help_4"), t("help_5"), t("help_6"),
                t("help_7"), t("help_8"), t("help_9"), t("help_10"), t("help_11"), t("help_12"),
                t("help_13"), t("help_14"), t("help_15"), t("help_16")
        };
    }

    /** Number of rows in the table (used by tests). */
    public static int rowCount() { return ROWS.length; }

    public static String keyAt(int i) { return ROWS[i][0]; }

    public static String enAt(int i) { return ROWS[i][1]; }

    public static String faAt(int i) { return ROWS[i][2]; }
}
