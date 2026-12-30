# Neon Duel 3.3.1

## English

### Fixes & hardening
- All link-queue notifications now happen inside the monitor; `close()` and peer disconnect are
  covered by JVM tests (queues cleared, stale-generation callbacks/lines ignored, `onDisconnected`
  fires exactly once).
- Guest win/lose sound fixed: the winner is sent inside the reliable event line, so the guest no
  longer hears the lose sound when the win event arrives before the state packet.
- Guest smash epoch and local charge reset to zero when a new match starts.
- Opening the exit-confirmation dialog pauses the game and tells the opponent to pause too; closing
  the dialog resumes with the 3-2-1 countdown.
- Protocol is now **ND5**; 3.3 and 3.3.1 are not compatible — both phones must run 3.3.1.

### Upgrading from 3.2 (uninstall and reinstall)
3.2 and older were signed with the old, publicly committed key. 3.3+ uses a new private key, so
Android refuses to install 3.3.1 over 3.2:
1. Uninstall **Neon Duel** on both phones.
2. Install the 3.3.1 APK from this release on both phones.
3. Allow "install unknown apps" and grant "Nearby devices" again.
Uninstalling clears local stats and settings. From 3.3 onward the in-app updater works normally.

---

## فارسی

### رفع‌ها و مستحکم‌سازی
- همهٔ notifyAllهای صف اتصال داخل مانیتور هستند؛ `close()` و قطع اتصال با تست JVM پوشش داده شد
  (پاک‌شدن صف‌ها، نادیده‌گرفتن نسل قدیمی، اجرای دقیقاً یک‌بار `onDisconnected`).
- رفع صدای برد/باخت مهمان: برنده داخل خط رویداد مطمئن فرستاده می‌شود و به ترتیب رسیدن بستهٔ وضعیت
  وابسته نیست.
- epoch اسمش و شارژ محلی مهمان با شروع مسابقهٔ جدید صفر می‌شود.
- باز شدن پنجرهٔ تأیید خروج بازی را متوقف می‌کند و به حریف هم خبر می‌دهد؛ بستن پنجره با شمارش
  ۳-۲-۱ ادامه می‌یابد.
- پروتکل اکنون **ND5** است؛ نسخهٔ ۳٫۳ و ۳٫۳٫۱ با هم بازی نمی‌کنند — هر دو گوشی باید ۳٫۳٫۱ باشند.

### ارتقا از ۳٫۲ (حذف و نصب دوباره)
نسخهٔ ۳٫۲ و قبل‌تر با کلید قدیمیِ منتشرشده امضا شده بودند و از ۳٫۳ کلید خصوصی جدید به کار رفته
است؛ بنابراین اندروید نصب ۳٫۳٫۱ روی ۳٫۲ را رد می‌کند:
۱. روی هر دو گوشی برنامهٔ **Neon Duel** را حذف کنید.
۲. APK نسخهٔ ۳٫۳٫۱ را از همین ریلیز روی هر دو گوشی نصب کنید.
۳. دوباره «نصب برنامه‌های ناشناس» را اجازه دهید و مجوز «دستگاه‌های نزدیک» را بدهید.
با حذف برنامه، آمار و تنظیمات محلی پاک می‌شود. از ۳٫۳ به بعد به‌روزرسانی داخل برنامه عادی کار می‌کند.

---

# Neon Duel 3.3

## English

### Security & release
- **Signing key is no longer in the repository.** Release builds read `NEONDUEL_KEYSTORE`,
  `NEONDUEL_KEYSTORE_PASSWORD`, `NEONDUEL_KEY_ALIAS` and `NEONDUEL_KEY_PASSWORD` from the
  environment (CI: GitHub Secrets); a release build without them fails on purpose.
- **Signed releases only from a version tag** (`v3.3`); tests and lint run on every push/PR.
- **Updates are verified before install**: SHA-256 digest is mandatory, the APK's signing
  certificate must match the installed app, and its versionCode must be newer. Missing digest,
  wrong digest or wrong signer = the file is deleted and never handed to the installer.
- Updates download into the app's private storage; cancel/Back really stops the transfer and
  deletes the partial file; an update that finishes in the background waits for the app to
  return before opening the installer.

### Connection & protocol (ND4)
- New **ND4** protocol: both phones must run the same version (mismatch is detected and shown).
- Guest now hears and sees **every event** (hit, wall, shield, bumper, power-up, goal, win, smash)
  via a reliable event line; guest's charge is cleared by an explicit smash sequence number
  instead of guessing, and stale input can no longer re-arm it.
- Guest view is **interpolated** toward the host snapshot and reflects off the side walls.
- Two-way **heartbeat with timeout**: pausing the app freezes the match on both phones and
  resuming counts down 3-2-1 before play continues (practice pauses the same way).
- Failed join keeps the device list so the user can retry immediately.
- Discoverable hosting asks for the Android 12+ **Nearby devices (advertise)** permission and
  offers a "Make discoverable again" button (also after the 5-minute window).
- Fixed: stats were recorded only for the first match — now every finished match counts, and
  solo-practice stats are stored separately from duel stats.

### Controls & polish
- Exit/Back mid-match asks for confirmation; taps are ignored for ~1 s after a match ends;
  lifting the active finger while a second finger is down releases the paddle correctly.
- Android 8–12 sound fix (`writeBytes` API 33 crash removed — regression from 3.2 review).
- Reduced per-frame allocations; optional **Reduce shake & flash** setting.
- Help/README no longer mention cubes; overdrive text matches the game (court turns red,
  centre bumper appears; the ball only gets "hot" from a smash).
- Android 11 and older: warns when Location is off (needed for scanning) and links to settings;
  permanently denied permissions offer a shortcut to app settings.

### Still requires real phones
- Real Bluetooth pairing and the two-phone scenarios (disconnect, phone call, backgrounding,
  cancel while connecting) need two physical devices; the emulator has no working BT adapter.

---

## فارسی

### امنیت و انتشار
- **کلید امضا دیگر در مخزن نیست.** بیلدهای ریلیز کلید را از متغیرهای محیطی
  (`NEONDUEL_KEYSTORE`، `NEONDUEL_KEYSTORE_PASSWORD`، `NEONDUEL_KEY_ALIAS`،
  `NEONDUEL_KEY_PASSWORD`) می‌خوانند (در CI از GitHub Secrets)؛ نبودشان بیلد ریلیز را عمداً متوقف می‌کند.
- **ریلیز فقط با تگ نسخه** (`v3.3`) منتشر می‌شود؛ تست و lint روی هر push/PR اجرا می‌شود.
- **به‌روزرسانی پیش از نصب بررسی می‌شود**: وجود SHA-256 اجباری است، امضای APK باید با برنامه
  نصب‌شده یکی باشد و versionCode باید بزرگ‌تر باشد. نبود/نادرستی digest یا امضا = فایل پاک می‌شود
  و هرگز به نصب‌کننده نمی‌رسد.
- دانلود در حافظه خصوصی برنامه ذخیره می‌شود؛ لغو/Back واقعاً اتصال را قطع و فایل ناقص را پاک
  می‌کند؛ اگر دانلود وقتی برنامه در پس‌زمینه است تمام شود، نصب تا بازگشت به برنامه صبر می‌کند.

### اتصال و پروتکل (ND4)
- پروتکل جدید **ND4**: هر دو گوشی باید هم‌نسخه باشند (ناسازگاری تشخیص داده و نمایش داده می‌شود).
- مهمان اکنون **همه رویدادها** را می‌بیند و می‌شنود (ضربه، دیوار، سپر، bumper، پاورآپ، گل، برد،
  اسمش) از طریق خط رویداد مطمئن؛ شارژ مهمان با شماره صریح اسمش صفر می‌شود و ورودی قدیمی دیگر
  نمی‌تواند شارژ را دوباره مسلح کند.
- نمای مهمان بین اسنپ‌شات‌ها **درون‌یابی** می‌شود و توپ هنگام رسیدن به دیوار بازتاب می‌کند.
- **ضربان دوطرفه با timeout**: رفتن برنامه به پس‌زمینه بازی را روی هر دو گوشی متوقف می‌کند و
  بازگشت با شمارش ۳-۲-۱ ادامه می‌یابد (تمرین هم همین‌طور).
- اتصال ناموفق در فهرست دستگاه‌ها می‌ماند تا دوباره تلاش شود.
- میزبانی قابل‌شناسایی مجوز **دستگاه‌های نزدیک (advertise)** اندروید ۱۲+ را می‌خواهد و دکمه
  «دوباره قابل شناسایی شو» دارد (بعد از ۵ دقیقه هم).
- رفع شد: آمار فقط برای اولین مسابقه ثبت می‌شد — اکنون هر مسابقه شمرده می‌شود و آمار تمرین از
  آمار دونفره جداست.

### کنترل و ظاهر
- خروج/Back وسط مسابقه تأیید می‌خواهد؛ لمس حدود ۱ ثانیه بعد از پایان مسابقه نادیده گرفته می‌شود؛
  برداشتن انگشت فعال با وجود انگشت دوم پدال را درست رها می‌کند.
- رفع صدای اندروید ۸ تا ۱۲ (`writeBytes` مربوط به API 33 — رگرسیون بررسی نسخه ۳٫۲).
- کاهش تخصیص حافظه در هر فریم؛ تنظیم اختیاری **کاهش لرزش و چشمک**.
- راهنما/README دیگر «مکعب» نمی‌گوید؛ متن اوردرایو با بازی یکی شد (زمین قرمز و bumper مرکزی؛
  توپ فقط با اسمش داغ می‌شود).
- اندروید ۱۱ و پایین‌تر: خاموش بودن Location (لازم برای جستجو) هشدار و لینک تنظیمات دارد؛
  مجوز ردشده دائمی میان‌بر تنظیمات برنامه می‌دهد.

### هنوز نیازمند گوشی واقعی
- جفت‌شدن واقعی بلوتوث و سناریوهای دو گوشی (قطع اتصال، تماس، پس‌زمینه، لغو هنگام اتصال) به دو
  گوشی فیزیکی نیاز دارد؛ امولاتور آداپتور بلوتوث کارآمد ندارد.
