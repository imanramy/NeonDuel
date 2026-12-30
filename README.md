# Neon Duel 3.2 — two-player Bluetooth paddle game

A neon Pong-style duel for two phones over **Bluetooth Classic (RFCOMM)** — no internet, no server,
no account. Android 8+ (minSdk 26), Java only, zero third-party libraries.

- Ready APK: `build/NeonDuel-3.2.apk`
- Package: `com.hermes.duel` • version 3.2 (versionCode 6) • targetSdk 35
- Protocol: `ND3` — both phones must run the same version (a mismatch is detected on connect)
- Repo: https://github.com/imanramy/NeonDuel (public) • Releases: https://github.com/imanramy/NeonDuel/releases
- License: Apache License 2.0 (see `LICENSE`)

---

## English

### What's new in 3.2
- **Two languages, English and Persian** — English is the default on first launch; switch any time in
  **Settings → Language**. The choice is saved; all screens, HUD text and messages follow it (RTL for
  Persian).
- **In-app updater with a progress bar** — when a newer GitHub release exists, a green banner appears on
  the menu; tapping it opens an in-app update screen with a neon progress bar and percentage, then hands
  the downloaded APK to the Android installer (the one system dialog Android requires). Before the APK
  reaches the installer it is checked against the SHA-256 digest published by the GitHub release, and its
  signing certificate must match the installed app — a wrong or tampered download is deleted.
- **Version label** at the bottom of the first screen and a manual “Check for updates” in Settings.

### Install
1. Copy the APK to both phones and install it (allow “install unknown apps”).
2. On first launch grant the “Nearby devices” permission.
3. To play, both phones need the same version (the app warns otherwise).

### Play
| Step | Phone one (host) | Phone two (guest) |
|---|---|---|
| 1 | Bluetooth on → **Host game** | Bluetooth on → **Join game** |
| 2 | Stays discoverable for 5 minutes | **Scan for devices** → pick the host's name |
| 3 | Match starts automatically | Match starts automatically |

- Drag anywhere to move your paddle (host: cyan, bottom; guest: magenta, its own bottom in a mirrored view).
- First to **7 points** wins the match; best-of-3 wins the **series**; tap to play again.
- **Charge & smash**: hold your finger still until the charge bar turns gold, then hit — the return is
  faster and spinnier, and the ball goes “hot”. You can see the opponent's charge bar too.
- **Overdrive**: from an 8-hit rally a centre bumper appears, the court turns red and the ball heats up.
- **Power-ups** (collect with the ball, they activate for whoever hit last): green = wider paddle (7s),
  yellow = opponent frozen (3.5s), blue = 6s wall shield in front of your goal (go around it),
  purple = ball slowed to 55% (4.5s).
- **Match point** banner at 6 points, live Bluetooth latency readout, **Practice vs AI** with three
  difficulty levels, in-game exit button in the bottom margin.

### Architecture
```
app/src/main/java/com/hermes/duel/
  GameEngine.java      pure game logic (no Android imports) → JVM-testable
  Protocol.java        ND3 line protocol: 30 Hz state, input+charge, ping
  Version.java         dotted version compare (used by the update checker)
  S.java               all UI strings in English + Persian
  BtLink.java          RFCOMM socket, reader thread, main-thread callbacks
  GameView.java        Canvas renderer, touch, charge, HUD, 3-level AI
  NeonProgressView.java neon progress bar for the update screen
  UpdateChecker.java   GitHub releases API + APK download
  ApkProvider.java     read-only ContentProvider that hands the APK to the installer
  Sfx.java             procedural WAV sound effects (SoundPool)
  MainActivity.java    screens, permissions, discovery, settings, stats, updates
tools/EngineTest.java  114 JVM checks (engine, protocol, versions, strings, robustness)
tools/measure_paddle.py  pixel measurement of paddle position from a screenshot
tools/autoplay.py       touch bot for on-device testing
tools/publish.py        one-shot repo creation + push + release (token in .gh_token)
```

### Protocol ND3
- Host → guest: `S,bx,by,vx,vy,ph,pg,sh,sg,wideH,wideG,freezeH,freezeG,alive,serveTimer,winner,pwType,pwX,pwY,lastHitter,wallH,wallG,wallHx,wallGx,slow,rally,maxRally,goalFlash,goalFlashSide,chargeH,chargeG,hot,seriesH,seriesG` (34 tokens, ~110 bytes).
- Guest → host: `I,<x>,<charge>`, `R` (rematch), `P,<ms>` (ping RTT). Handshake: `HELLO ND3`.
- Paddle ownership: the host owns `ph/targetH`, the guest owns `pg/targetG`; the state line never
  overwrites the guest's own target, and guest input never touches the host paddle.

### Build & test
```bash
./gradlew assembleDebug                 # → app/build/outputs/apk/debug/app-debug.apk
javac -encoding UTF-8 -d build/test app/src/main/java/com/hermes/duel/{GameEngine,Protocol,Version,S}.java tools/EngineTest.java
java -cp build/test com.hermes.duel.EngineTest
```

### Automatic publishing
- `.github/workflows/release.yml`: every push to `main` runs the JVM tests, builds the APK and
  creates/updates the GitHub release `v<versionName>` with the APK asset (that asset is what the in-app
  updater downloads).
- `.githooks/post-commit` (`git config core.hooksPath .githooks`) pushes every commit automatically;
  auth comes from `gh auth token`, then `.gh_token`.
- Bump `versionName`/`versionCode` in `app/build.gradle` for a new release; all builds (local and CI)
  sign with the committed `app/keystore/neonduel.keystore` so updates install over the previous version.

### Test status (3.2)
- ✅ 114 JVM checks (engine, protocol round-trip, charge/smash, overdrive, series, string table, zero-dt/NaN guards, power-up timing).
- ✅ Update download verified against the release's `sha256:` digest and the app's signing certificate, then handed to the installer.
- ✅ Emulator (API 36): English default, Persian switch, in-app update screen progress bar, installer handoff.
- ⚠️ Real Bluetooth pairing still needs two physical phones (the emulator has no working BT adapter).

---

## فارسی

بازی پدال و توپ (سبک Pong نئونی) برای دو نفر روی دو گوشی اندروید، با اتصال مستقیم **Bluetooth Classic (RFCOMM)** — بدون اینترنت، بدون سرور، بدون حساب کاربری. اندروید ۸ به بالا، فقط Java، بدون هیچ کتابخانه خارجی.

- APK آماده: `build/NeonDuel-3.2.apk`
- پکیج: `com.hermes.duel` • نسخه ۳٫۲ (versionCode 6) • targetSdk 35
- پروتکل: `ND3` — هر دو گوشی باید هم‌نسخه باشند (عدم تطابق در اتصال تشخیص داده می‌شود)
- مخزن: https://github.com/imanramy/NeonDuel (عمومی) • ریلیزها: https://github.com/imanramy/NeonDuel/releases
- مجوز: Apache License 2.0 (فایل `LICENSE`)

### تازه‌های نسخه ۳٫۲
- **دو زبانه: انگلیسی و فارسی** — زبان اولیه انگلیسی است؛ از **تنظیمات ← زبان** هر زمان قابل تغییر است و ذخیره می‌شود. همه صفحه‌ها، نوشته‌های HUD و پیام‌ها از آن پیروی می‌کنند (فارسی راست‌به‌چپ).
- **به‌روزرسانی داخل برنامه با نوار درصد** — وقتی ریلیز جدیدی در گیت‌هاب باشد، بنر سبز بالای منو ظاهر
  می‌شود؛ با زدن آن یک صفحه به‌روزرسانی داخل خود برنامه با نوار نئونی و درصد باز می‌شود و پس از دانلود،
  APK به نصب‌کننده اندروید تحویل داده می‌شود (تنها دیالوگ سیستمی که اندروید الزام می‌کند). پیش از تحویل،
  SHA-256 فایل با digest منتشرشده در ریلیز گیت‌هاب و امضای APK با برنامه نصب‌شده مقایسه می‌شود؛ فایل
  ناسالم پاک می‌شود.
- **نمایش نسخه** در پایین صفحه اول و گزینه «بررسی به‌روزرسانی» در تنظیمات.

### نصب
1. APK را روی هر دو گوشی نصب کنید (اجازه «نصب از منابع ناشناس»).
2. در اولین اجرا مجوز «دستگاه‌های نزدیک» را بدهید.
3. برای بازی، نسخه هر دو گوشی باید یکی باشد (برنامه هشدار می‌دهد).

### بازی
| مرحله | گوشی اول (میزبان) | گوشی دوم (مهمان) |
|---|---|---|
| ۱ | بلوتوث روشن → **میزبانی بازی** | بلوتوث روشن → **پیوستن به بازی** |
| ۲ | تا ۵ دقیقه قابل شناسایی می‌ماند | **جستجوی دستگاه جدید** → نام گوشی میزبان |
| ۳ | بازی خودکار شروع می‌شود | بازی خودکار شروع می‌شود |

- پدال خود را با کشیدن انگشت حرکت دهید (میزبان: آبی پایین؛ مهمان: صورتی، در نمای قرینه پایینِ خودش).
- هر کس زودتر **۷ امتیاز** بگیرد بازی را می‌برد؛ **سری** بهترین از ۳ است؛ با یک ضربه بازی مجدد.
- **شارژ و اسمش**: انگشت را ثابت نگه دار تا نوار شارژ طلایی شود، بعد ضربه بزن — برگشت سریع‌تر و چرخش‌دارتر می‌شود و توپ «داغ» می‌شود. شارژ حریف را هم می‌بینی.
- **اوردرایو**: از رالی ۸ به بعد سپر مرکزی وارد میدان می‌شود، زمین قرمز می‌شود و توپ داغ‌تر.
- **پاورآپ‌ها** (با توپ بگیر، به آخرین ضربه‌زننده می‌رسد): سبز = پدال پهن (۷ث)، زرد = انجماد پدال حریف (۳٫۵ث)، آبی = سپر دیواری ۶ث جلوی دروازه (قابل دور زدن)، بنفش = کندی توپ ×۰٫۵۵ (۴٫۵ث).
- **مچ‌پوینت** در ۶ امتیاز، نمایش تأخیر واقعی بلوتوث، **تمرین با کامپیوتر** در سه سطح سختی، دکمه خروج در حاشیه پایین.

### معماری
```
app/src/main/java/com/hermes/duel/
  GameEngine.java       منطق خالص بازی (بدون API اندروید) → تست JVM
  Protocol.java         پروتکل ND3: وضعیت ۳۰Hz، ورودی+شارژ، ping
  Version.java          مقایسه نسخه («3.10» > «3.9»)
  S.java                همه رشته‌های رابط در انگلیسی و فارسی
  BtLink.java           سوکت RFCOMM، thread خواندن، callback روی main
  GameView.java         رندر Canvas، لمس، شارژ، HUD، AI سه‌سطحی
  NeonProgressView.java نوار نئونی درصد برای صفحه به‌روزرسانی
  UpdateChecker.java    API ریلیزهای گیت‌هاب + دانلود APK
  ApkProvider.java      ContentProvider فقط‌خواندنی برای تحویل APK به نصب‌کننده
  Sfx.java              افکت‌های صوتی WAV تولیدشده (SoundPool)
  MainActivity.java     صفحه‌ها، مجوزها، کشف دستگاه، تنظیمات، آمار، به‌روزرسانی
tools/EngineTest.java   ۱۱۴ بررسی JVM (موتور، پروتکل، نسخه، رشته‌ها، پایداری)
tools/measure_paddle.py  سنجش پیکسلی موقعیت پدال از اسکرین‌شات
tools/autoplay.py        ربات لمسی برای تست روی دستگاه
tools/publish.py         ساخت مخزن + push + ریلیز (توکن در .gh_token)
```

### پروتکل ND3
- میزبان → مهمان: `S,bx,by,vx,vy,ph,pg,sh,sg,wideH,wideG,freezeH,freezeG,alive,serveTimer,winner,pwType,pwX,pwY,lastHitter,wallH,wallG,wallHx,wallGx,slow,rally,maxRally,goalFlash,goalFlashSide,chargeH,chargeG,hot,seriesH,seriesG` (۳۴ توکن، ~۱۱۰ بایت).
- مهمان → میزبان: `I,<x>,<charge>`، `R` (بازی مجدد)، `P,<ms>` (ping). هندشیک: `HELLO ND3`.
- مالکیت پدال: میزبان مالک `ph/targetH`، مهمان مالک `pg/targetG`؛ خط وضعیت هرگز هدف پدال خودِ مهمان را بازنویسی نمی‌کند و ورودی مهمان هرگز پدال میزبان را تغییر نمی‌دهد.

### ساخت و تست
```bash
./gradlew assembleDebug                 # → app/build/outputs/apk/debug/app-debug.apk
javac -encoding UTF-8 -d build/test app/src/main/java/com/hermes/duel/{GameEngine,Protocol,Version,S}.java tools/EngineTest.java
java -cp build/test com.hermes.duel.EngineTest
```

### انتشار خودکار
- `.github/workflows/release.yml`: هر push به `main` → تست‌های JVM → ساخت APK → ساخت/به‌روزرسانی ریلیز `v<versionName>` با asset همان APK (همان فایلی که به‌روزرسان داخل برنامه دانلود می‌کند).
- `.githooks/post-commit` (فعال با `git config core.hooksPath .githooks`): هر commit را خودکار push می‌کند؛ احراز هویت از `gh auth token` و سپس `.gh_token`.
- برای ریلیز جدید `versionName`/`versionCode` را در `app/build.gradle` بالا ببرید؛ همه بیلدها (محلی و CI) با کلید `app/keystore/neonduel.keystore` امضا می‌شوند تا به‌روزرسانی روی نسخه قبلی نصب شود.

### وضعیت تست (۳٫۲)
- ✅ ۱۱۴ بررسی JVM (موتور، round-trip پروتکل، شارژ/اسمش، اوردرایو، سری، جدول رشته‌ها، محافظ dt=0/NaN، زمان‌بندی پاورآپ).
- ✅ دانلود به‌روزرسانی با digest از نوع `sha256:` و امضای برنامه بررسی و سپس به نصب‌کننده تحویل شد.
- ✅ امولاتور (API 36): انگلیسی پیش‌فرض، تغییر به فارسی، صفحه به‌روزرسانی با نوار درصد، تحویل به نصب‌کننده.
- ⚠️ اتصال واقعی بلوتوث بین دو گوشی هنوز به دو گوشی فیزیکی نیاز دارد (امولاتور آداپتور بلوتوث ندارد).
