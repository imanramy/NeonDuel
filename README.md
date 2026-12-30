# Neon Duel 3.3.1 — two-player Bluetooth paddle game

A neon Pong-style duel for two phones over **Bluetooth Classic (RFCOMM)** — no internet, no server,
no account. Android 8+ (minSdk 26), Java only, zero third-party libraries.

- Ready APK: `build/NeonDuel-3.3.1.apk`
- Package: `com.hermes.duel` • version 3.3.1 (versionCode 8) • targetSdk 35
- Protocol: `ND5` — both phones must run the same version (a mismatch is detected on connect)
- Repo: https://github.com/imanramy/NeonDuel (public) • Releases: https://github.com/imanramy/NeonDuel/releases
- License: Apache License 2.0 (see `LICENSE`)

---

## English

### What's new in 3.3.1
- **Link lifecycle hardened:** every queue notification in the link state happens inside its
  monitor; `close()` and peer disconnect are covered by JVM tests (queues cleared, stale-generation
  callbacks and queued lines ignored, `onDisconnected` fires exactly once).
- **Guest win/lose sound fixed:** the winner travels in the reliable event line (`V`), so the guest
  no longer plays the lose sound when the win event arrives before the state packet.
- **Clean slate on rematch:** the guest's smash epoch and charge reset to zero on a new match.
- **Exit dialog pauses the match:** opening the exit confirmation freezes the game and tells the
  opponent to pause too; dismissing it resumes with the 3-2-1 countdown.
- **Protocol ND5** — 3.3 and 3.3.1 are not compatible; both phones must run 3.3.1.

### What's new in 3.3
- **Security & signing:** the signing keystore is no longer in the repository. Release builds take
  `NEONDUEL_KEYSTORE`, `NEONDUEL_KEYSTORE_PASSWORD`, `NEONDUEL_KEY_ALIAS`, `NEONDUEL_KEY_PASSWORD`
  from the environment (CI: GitHub Secrets) and fail if they are missing. Releases are published only
  from a version tag `v3.3`; every push/PR runs the JVM tests and Android lint.
- **Verified updates:** the in-app updater requires a `sha256:` digest from the GitHub release,
  checks the
  downloaded APK's signing certificate against the installed app and accepts only a strictly newer
  `versionCode`. Downloads go to private internal storage, cancel really stops the transfer and
  deletes the partial file, and an update that finishes in the background waits for the app to
  come back before opening the installer.
- **ND5 protocol:** guest hears/sees every event (hit, wall, shield, bumper, power-up, goal, win,
  smash) exactly once via a reliable event line; guest charge is cleared by an explicit smash
  sequence and stale input cannot re-arm it; guest view is interpolated and reflects off the
  side walls; two-way heartbeat pauses both phones when one app goes to the background and resumes
  with a 3-2-1 countdown.
- **Fixes:** stats are recorded for every finished match (practice kept separately); join failures
  keep the device list for an instant retry; `BLUETOOTH_ADVERTISE` permission and a "Make
  discoverable again" button for Android 12+ (also after the 5-minute window); exit confirmation;
  ~1 s tap guard after a match; multi-touch paddle release; sound fixed on Android 8–12;
  Android 11- Location-off hint and settings shortcut for permanently denied permissions;
  optional Reduce shake & flash setting; less per-frame allocation.

### Install
1. Copy the APK to both phones and install it (allow "install unknown apps").
2. On first launch grant the "Nearby devices" permission.
3. To play, both phones need the same version (the app warns otherwise).
4. In-app updates need internet access to github.com; a release without a checksum is never
   installed automatically — the release page opens instead.

### Upgrading from 3.2 (uninstall first)
3.2 and older were signed with the old, published signing key. 3.3+ uses a new private key, so
Android refuses to install 3.3.1 over 3.2. **Uninstall Neon Duel on both phones first, then install
3.3.1** (uninstalling clears local stats and settings). From 3.3 onward the in-app updater works
normally.

### Play
| Step | Phone one (host) | Phone two (guest) |
|---|---|---|
| 1 | Bluetooth on → **Host game** | Bluetooth on → **Join game** |
| 2 | Stays discoverable for 5 minutes (button to refresh) | **Scan for devices** → pick the host's name |
| 3 | Match starts automatically | Match starts automatically |

- Drag anywhere to move your paddle (host: cyan, bottom; guest: magenta, its own bottom in a mirrored view).
- First to **7 points** wins the match; best-of-3 wins the **series**; tap to play again.
- **Charge & smash**: hold your finger still until the charge bar turns gold, then hit — the return is
  faster and spinnier, and the ball goes "hot". You can see the opponent's charge bar too.
- **Overdrive**: from an 8-hit rally a centre bumper appears and the court turns red.
- **Power-ups** (glowing rings, collected with the ball; they activate for whoever hit last):
  green = wider paddle (7s), yellow = opponent frozen (3.5s), blue = 6s wall shield in front of your
  goal (go around it), purple = ball slowed to 55% (4.5s).
- **Match point** banner at 6 points, live Bluetooth latency readout (hidden when stale), **Practice
  vs AI** with three difficulty levels, in-game exit button in the bottom margin (asks to confirm).

### Architecture
```
app/src/main/java/com/hermes/duel/
  GameEngine.java      pure game logic (no Android imports) → JVM-testable
  Protocol.java        ND5 line protocol: 30 Hz state, events, input+charge+epoch, ping/echo
  Version.java         dotted version compare (used by the update checker)
  UpdatePolicy.java    pure update rules: mandatory sha256 digest, versionCode must increase
  RoundStats.java      pure win/loss bookkeeping (duel and practice buckets)
  AiController.java    pure practice-AI logic (real-dt movement)
  S.java               all UI strings in English + Persian
  BtLink.java          RFCOMM sockets, writer thread (reliable FIFO + latest state), reader thread
  LinkSession.java     heartbeat/timeout, pause/resume, latency, protocol dispatch
  GameView.java        Canvas renderer, touch, charge, HUD, Choreographer frame loop
  NeonProgressView.java neon progress bar for the update screen
  UpdateChecker.java   GitHub releases API + APK signature/version verification
  UpdateManager.java   cancellable download into internal storage with .part staging
  ApkProvider.java     read-only ContentProvider limited to the private updates dir
  Sfx.java             procedural WAV sound effects (SoundPool)
  MainActivity.java    screens, permissions, discovery, settings, stats, update UI
tools/EngineTest.java  142 JVM checks (engine, protocol, policy, stats, AI, strings)
tools/measure_paddle.py  pixel measurement of paddle position from a screenshot
tools/autoplay.py       touch bot for on-device testing (finds adb via $ADB/$ANDROID_HOME/PATH)
```

### Protocol ND5
- Host → guest state (latest-only, ~30 Hz):
  `S,bx,by,vx,vy,ph,pg,sh,sg,wideH,wideG,freezeH,freezeG,alive,serveTimer,winner,pwType,pwX,pwY,lastHitter,wallH,wallG,wallHx,wallGx,slow,rally,maxRally,goalFlash,goalFlashSide,chargeH,chargeG,hot,seriesH,seriesG,tick,matchSeq,guestSmashSeq`
  (37 tokens; stale `tick`, out-of-range values and duplicate/old lines are rejected).
- Host → guest events (reliable FIFO): `V,evSeq,tick,evMask,paddleOwner,shieldOwner,smashOwner,scorer`
  (`evMask` bits: wall=1, paddle=2, score=4, power=8, win=16, shield=32, smash=64, bumper=128, overdrive=256).
- Guest → host input (latest-only): `I,<x>,<charge>,<smashEpoch>` — input with an epoch older than
  the host's `guestSmashSeq` cannot re-arm the charge.
- Handshake `HELLO ND5`; rematch `R` (host accepts only when a match has ended); pause `PAUSE`/`RESUME`;
  heartbeat `P,<elapsedRealtime>` answered with `E,<elapsedRealtime>`.
- Paddle ownership: the host owns `ph/targetH`, the guest owns `pg/targetG`; the state line never
  overwrites the guest's own target or its locally simulated charge.

### Build & test
```bash
./gradlew assembleDebug                 # -> app/build/outputs/apk/debug/app-debug.apk
javac -encoding UTF-8 -d build/test \
  app/src/main/java/com/hermes/duel/{GameEngine,Protocol,Version,S,AiController,LinkState,UpdatePolicy,RoundStats}.java \
  tools/EngineTest.java
java -cp build/test com.hermes.duel.EngineTest
./gradlew lintDebug                     # Android lint (abortOnError is on)
```

### Signing & release
- Release signing material is **never** stored in the repository. Locally export
  `NEONDUEL_KEYSTORE` (path to the `.jks`), `NEONDUEL_KEYSTORE_PASSWORD`, `NEONDUEL_KEY_ALIAS`,
  `NEONDUEL_KEY_PASSWORD`; in CI the same values come from GitHub Secrets
  (`NEONDUEL_KEYSTORE_BASE64` holds the base64 keystore file). `./gradlew assembleRelease` fails
  when they are missing.
- `.github/workflows/release.yml`: pushes/PRs run JVM tests, `assembleDebug` and `lintDebug`;
  pushing a tag `v<versionName>` (matching `app/build.gradle`) checks that `versionCode` increased
  over the previous tag, builds a signed `assembleRelease` APK and creates the GitHub release once
  (no clobber). Bump `versionName`/`versionCode` in `app/build.gradle` before tagging.
- In-app updates compare the release version with the installed one and require the release asset
  `NeonDuel-<version>.apk` plus its published `sha256:` digest; updates need internet access.

### Known limitation
- Real Bluetooth pairing and the two-phone scenarios (disconnects, phone calls, backgrounding,
  cancelling a connecting socket) need two physical phones — the emulator has no working BT adapter.

---

## فارسی

بازی پدال و توپ (سبک Pong نئونی) برای دو نفر روی دو گوشی اندروید، با اتصال مستقیم **Bluetooth Classic (RFCOMM)** — بدون اینترنت، بدون سرور، بدون حساب کاربری. اندروید ۸ به بالا، فقط Java، بدون هیچ کتابخانه خارجی.

- APK آماده: `build/NeonDuel-3.3.1.apk`
- پکیج: `com.hermes.duel` • نسخه ۳٫۳٫۱ (versionCode 8) • targetSdk 35
- پروتکل: `ND5` — هر دو گوشی باید هم‌نسخه باشند (عدم تطابق در اتصال تشخیص داده می‌شود)
- مخزن: https://github.com/imanramy/NeonDuel (عمومی) • ریلیزها: https://github.com/imanramy/NeonDuel/releases
- مجوز: Apache License 2.0 (فایل `LICENSE`)

### تازه‌های نسخه ۳٫۳٫۱
- **چرخهٔ اتصال مستحکم‌تر:** همهٔ notifyAllهای صف در LinkState داخل مانیتور هستند؛ `close()` و قطع
  اتصال با تست JVM پوشش داده شد (پاک‌شدن صف‌ها، نادیده‌گرفتن callback/خط‌های نسل قدیمی، یک‌بار اجرا
  شدن `onDisconnected`).
- **رفع صدای برد/باخت مهمان:** برنده داخل خط رویداد مطمئن (`V`) فرستاده می‌شود تا اگر رویداد برد
  قبل از بسته وضعیت برسد، مهمان اشتباه صدای باخت نشنود.
- **شروع تمیز در بازی مجدد:** epoch اسمش و شارژ مهمان در مسابقهٔ جدید صفر می‌شود.
- **توقف هنگام پنجرهٔ خروج:** باز شدن پنجرهٔ تأیید خروج بازی را متوقف می‌کند و به حریف هم خبر
  می‌دهد؛ بستن آن با شمارش ۳-۲-۱ ادامه می‌یابد.
- **پروتکل ND5** — نسخهٔ ۳٫۳ و ۳٫۳٫۱ با هم سازگار نیستند؛ هر دو گوشی باید ۳٫۳٫۱ باشند.

### تازه‌های نسخه ۳٫۳
- **امنیت و امضا:** کلید امضا دیگر در مخزن نیست. بیلد ریلیز مقادیر `NEONDUEL_KEYSTORE`،
  `NEONDUEL_KEYSTORE_PASSWORD`، `NEONDUEL_KEY_ALIAS` و `NEONDUEL_KEY_PASSWORD` را از محیط
  می‌خواند (در CI از GitHub Secrets) و بدون آن‌ها شکست می‌خورد. ریلیز فقط با تگ نسخه `v3.3`
  منتشر می‌شود؛ هر push/PR تست JVM و lint اندروید را اجرا می‌کند.
- **به‌روزرسانی تأییدشده:** به‌روزرسان داخل برنامه وجود `digest` از نوع `sha256:` را اجباری
  می‌کند، امضای APK دانلودشده را با برنامه نصب‌شده می‌سنجد و فقط `versionCode` بزرگ‌تر را
  می‌پذیرد. دانلود در حافظه خصوصی برنامه انجام می‌شود، لغو واقعاً انتقال را قطع و فایل ناقص را پاک
  می‌کند، و اگر دانلود در پس‌زمینه تمام شود نصب تا بازگشت به برنامه صبر می‌کند.
- **پروتکل ND5:** مهمان هر رویداد (ضربه، دیوار، سپر، bumper، پاورآپ، گل، برد، اسمش) را دقیقاً یک
  بار از خط رویداد مطمئن می‌گیرد؛ شارژ مهمان با شماره صریح اسمش صفر می‌شود و ورودی قدیمی نمی‌تواند
  آن را دوباره مسلح کند؛ نمای مهمان درون‌یابی می‌شود و توپ به دیوار بازتاب می‌کند؛ ضربان دوطرفه
  با رفتن یکی به پس‌زمینه هر دو گوشی را متوقف و بازگشت را با شمارش ۳-۲-۱ ادامه می‌دهد.
- **رفع‌ها:** آمار هر مسابقه ثبت می‌شود (تمرین جدا)؛ اتصال ناموفق در فهرست دستگاه‌ها می‌ماند؛
  مجوز `BLUETOOTH_ADVERTISE` و دکمه «دوباره قابل شناسایی شو» برای اندروید ۱۲+ (بعد از ۵ دقیقه هم)؛
  تأیید خروج؛ نادیده گرفتن لمس تا ~۱ ثانیه بعد از پایان مسابقه؛ رهاسازی درست پدال با چند انگشت؛
  رفع صدای اندروید ۸ تا ۱۲؛ راهنمای روشن بودن Location در اندروید ۱۱- و میان‌بر تنظیمات برای
  مجوز ردشده دائمی؛ تنظیم اختیاری کاهش لرزش و چشمک؛ کاهش تخصیص حافظه در هر فریم.

### نصب
1. APK را روی هر دو گوشی نصب کنید (اجازه «نصب از منابع ناشناس»).
2. در اولین اجرا مجوز «دستگاه‌های نزدیک» را بدهید.
3. هر دو گوشی باید هم‌نسخه باشند (برنامه هشدار می‌دهد).
4. به‌روزرسانی داخل برنامه به اینترنت و دسترسی به github.com نیاز دارد؛ ریلیزی که چک‌سام ندارد
   هرگز خودکار نصب نمی‌شود و صفحه انتشار باز می‌شود.

### ارتقا از ۳٫۲ (اول حذف کنید)
نسخهٔ ۳٫۲ و قبل‌تر با کلید امضای قدیمیِ منتشرشده امضا شده بودند. نسخهٔ ۳٫۳ به بعد با کلید خصوصی
جدید امضا می‌شود، بنابراین اندروید نصب ۳٫۳٫۱ روی ۳٫۲ را رد می‌کند. **ابتدا روی هر دو گوشی برنامه
را حذف کنید و سپس ۳٫۳٫۱ را نصب کنید** (حذف برنامه آمار و تنظیمات محلی را پاک می‌کند). از ۳٫۳ به
بعد به‌روزرسانی داخل برنامه عادی کار می‌کند.

### بازی
| مرحله | گوشی اول (میزبان) | گوشی دوم (مهمان) |
|---|---|---|
| ۱ | بلوتوث روشن → **میزبانی بازی** | بلوتوث روشن → **پیوستن به بازی** |
| ۲ | ۵ دقیقه قابل شناسایی (دکمه تمدید) | **جستجوی دستگاه جدید** → نام میزبان |
| ۳ | بازی خودکار شروع می‌شود | بازی خودکار شروع می‌شود |

- پدال خود را با کشیدن انگشت حرکت دهید (میزبان: آبی پایین؛ مهمان: صورتی، در نمای قرینه پایینِ خودش).
- هر کس زودتر **۷ امتیاز** بگیرد بازی را می‌برد؛ **سری** بهترین از ۳ است؛ با یک ضربه بازی مجدد.
- **شارژ و اسمش**: انگشت را ثابت نگه دار تا نوار شارژ طلایی شود، بعد ضربه بزن — برگشت سریع‌تر و
  چرخش‌دارتر می‌شود و توپ «داغ» می‌شود. شارژ حریف را هم می‌بینی.
- **اوردرایو**: از رالی ۸ به بعد سپر مرکزی وارد میدان می‌شود و زمین قرمز می‌شود.
- **پاورآپ‌ها** (حلقه‌های نورانی، با توپ بگیر؛ به آخرین ضربه‌زننده می‌رسد): سبز = پدال پهن (۷ث)،
  زرد = انجماد پدال حریف (۳٫۵ث)، آبی = سپر دیواری ۶ث جلوی دروازه (قابل دور زدن)، بنفش = کندی توپ
  ×۰٫۵۵ (۴٫۵ث).
- **مچ‌پوینت** در ۶ امتیاز، نمایش تأخیر واقعی بلوتوث (اگر کهنه باشد پنهان می‌شود)، **تمرین با
  کامپیوتر** در سه سطح سختی، دکمه خروج در حاشیه پایین (با تأیید).

### معماری
```
GameEngine.java       منطق خالص بازی (بدون API اندروید) → تست JVM
Protocol.java         پروتکل ND5: وضعیت ۳۰Hz، رویدادها، ورودی+شارژ+epoch، ping/echo
Version.java          مقایسه نسخه («3.10» > «3.9»)
UpdatePolicy.java     قواعد خالص به‌روزرسانی: digest اجباری sha256، افزایش versionCode
RoundStats.java       آمار برد/باخت (دونفره و تمرین جدا)
AiController.java     منطق خالص AI تمرین (حرکت با dt واقعی)
S.java                همه رشته‌های رابط در انگلیسی و فارسی
BtLink.java           سوکت RFCOMM، ترد نویسنده (FIFO مطمئن + آخرین وضعیت)، ترد خواننده
LinkSession.java      ضربان/timeout، توقف/ادامه، تأخیر، توزیع پیام‌های پروتکل
GameView.java         رندر Canvas، لمس، شارژ، HUD، حلقه فریم با Choreographer
NeonProgressView.java نوار نئونی درصد برای صفحه به‌روزرسانی
UpdateChecker.java    API ریلیزهای گیت‌هاب + بررسی امضا/نسخه APK
UpdateManager.java    دانلود قابل لغو در حافظه داخلی با فایل موقت .part
ApkProvider.java      ContentProvider فقط‌خواندنی محدود به پوشه خصوصی updates
Sfx.java              افکت‌های صوتی WAV تولیدشده (SoundPool)
MainActivity.java     صفحه‌ها، مجوزها، کشف دستگاه، تنظیمات، آمار، رابط به‌روزرسانی
tools/EngineTest.java  ۱۴۲ بررسی JVM (موتور، پروتکل، سیاست، آمار، AI، رشته‌ها)
tools/measure_paddle.py  سنجش پیکسلی موقعیت پدال از اسکرین‌شات
tools/autoplay.py        ربات لمسی برای تست روی دستگاه (adb را از $ADB/$ANDROID_HOME/PATH می‌یابد)
```

### پروتکل ND5
- میزبان → مهمان (فقط آخرین نسخه، ~۳۰Hz): `S,bx,by,vx,vy,ph,pg,sh,sg,wideH,wideG,freezeH,freezeG,alive,serveTimer,winner,pwType,pwX,pwY,lastHitter,wallH,wallG,wallHx,wallGx,slow,rally,maxRally,goalFlash,goalFlashSide,chargeH,chargeG,hot,seriesH,seriesG,tick,matchSeq,guestSmashSeq`
  (۳۷ توکن؛ `tick` قدیمی، مقدار خارج از محدوده و پیام تکراری/کهنه رد می‌شود).
- میزبان → مهمان (رویدادها، صف مطمئن): `V,evSeq,tick,evMask,paddleOwner,shieldOwner,smashOwner,scorer`
  (بیت‌های `evMask`: دیوار=1، ضربه=2، گل=4، قدرت=8، برد=16، سپر=32، اسمش=64، bumper=128، اوردرایو=256).
- مهمان → میزبان (ورودی، فقط آخرین نسخه): `I,<x>,<charge>,<smashEpoch>` — ورودی با epoch قدیمی‌تر از
  `guestSmashSeq` نمی‌تواند شارژ را دوباره مسلح کند.
- هندشیک `HELLO ND5`؛ بازی مجدد `R` (میزبان فقط بعد از پایان مسابقه می‌پذیرد)؛ توقف/ادامه `PAUSE`/`RESUME`؛
  ضربان `P,<elapsedRealtime>` و پاسخ `E,<elapsedRealtime>`.
- مالکیت پدال: میزبان مالک `ph/targetH`، مهمان مالک `pg/targetG`؛ خط وضعیت هرگز هدف پدال خودِ مهمان
  یا شارژ محلی او را بازنویسی نمی‌کند.

### ساخت و تست
```bash
./gradlew assembleDebug                 # → app/build/outputs/apk/debug/app-debug.apk
javac -encoding UTF-8 -d build/test \
  app/src/main/java/com/hermes/duel/{GameEngine,Protocol,Version,S,AiController,LinkState,UpdatePolicy,RoundStats}.java \
  tools/EngineTest.java
java -cp build/test com.hermes.duel.EngineTest
./gradlew lintDebug                     # lint اندروید (abortOnError فعال است)
```

### امضا و انتشار
- کلید امضا **هرگز** در مخزن نگه‌داری نمی‌شود. محلی متغیرهای `NEONDUEL_KEYSTORE` (مسیر فایل `.jks`)،
  `NEONDUEL_KEYSTORE_PASSWORD`، `NEONDUEL_KEY_ALIAS` و `NEONDUEL_KEY_PASSWORD` را export کنید؛ در CI
  همین مقادیر از GitHub Secrets می‌آیند (`NEONDUEL_KEYSTORE_BASE64` محتوای base64 فایل کلید است).
  `./gradlew assembleRelease` بدون آن‌ها شکست می‌خورد.
- `.github/workflows/release.yml`: push/PR تست JVM، `assembleDebug` و `lintDebug` را اجرا می‌کند؛
  push تگ `v<versionName>` (هم‌نام با `app/build.gradle`) افزایش `versionCode` نسبت به تگ قبلی را
  بررسی می‌کند، `assembleRelease` امضاشده می‌سازد و ریلیز گیت‌هاب را فقط یک بار ایجاد می‌کند (بدون clobber).
  قبل از تگ‌زدن `versionName`/`versionCode` را در `app/build.gradle` بالا ببرید.
- به‌روزرسان داخل برنامه نسخه ریلیز را با نسخه نصب‌شده مقایسه می‌کند و به asset با نام
  `NeonDuel-<version>.apk` و `digest` از نوع `sha256:` نیاز دارد؛ به‌روزرسانی به اینترنت نیاز دارد.

### محدودیت شناخته‌شده
- جفت‌شدن واقعی بلوتوث و سناریوهای دو گوشی (قطع اتصال، تماس، پس‌زمینه، لغو هنگام اتصال) به دو گوشی
  فیزیکی نیاز دارد — امولاتور آداپتور بلوتوث کارآمد ندارد.
