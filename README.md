<div align="center">
  <img src="https://raw.githubusercontent.com/aishervin/Hybrid_v2ray_scanner/main/docs/assets/hybrid-scanner-banner.svg" alt="SHΞN — Hybrid Scanner" width="100%" />
  <br />

  <h1>Hybrid Scanner · Android Edition</h1>
  <p><strong>SHΞN™ · Native Kotlin + Jetpack Compose V2Ray / Xray Subscription Analyzer</strong></p>

  <p>
    <img src="https://img.shields.io/badge/Kotlin-2.2-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin" />
    <img src="https://img.shields.io/badge/Jetpack_Compose-M3-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose" />
    <img src="https://img.shields.io/badge/libXray-v26-ff7a00?style=for-the-badge" alt="libXray Core" />
    <img src="https://img.shields.io/badge/License-MIT-8b5cf6?style=for-the-badge" alt="MIT License" />
  </p>
</div>

---

<div dir="rtl" align="right">

## درباره‌ی نسخه‌ی اندروید

**Hybrid Scanner** یک اپلیکیشن بومی اندروید (Kotlin + Jetpack Compose) برای استخراج، امتیازدهی، فیلترینگ و آزمایش چهارمرحله‌ای کانفیگ‌های **V2Ray / Xray** با هسته‌ی واقعی **libXray** درون برنامه است — بدون نیاز به Termux یا سرور محلی.

### ویژگی‌ها
- **استخراج و فیلتر هوشمند (SPLITTΞR):** دریافت موازی از آدرس‌های اشتراک، متن خام، Base64، Clash YAML، JSON یا فایل متنی (با مخزن پیش‌فرض ۵۶+ سورس)، امتیازدهی، حذف موارد تکراری و اعمال Remark دلخواه.
- **پشتیبانی پروتکل‌ها و ترنسپورت‌ها:** VLESS، VMess، Trojan، Shadowsocks (با پشتیبانی TLS، Reality، WS، gRPC، TCP، HTTPUpgrade، SplitHTTP/XHTTP، H2، QUIC، mKCP).
- **پیش‌پرواز شبکه (Pre-Flight):** تشخیص Wi-Fi/دیتا، اپراتور، IPv4/IPv6، VPN فعال، IP خروجی، وضعیت DNS و دسترسی مستقیم TLS؛ سپس پروفایل اسکن (تایم‌اوت، حجم داده و هم‌زمانی) به‌صورت خودکار کالیبره می‌شود. کارت خلاصه در صفحه‌ی اسکن نمایش داده می‌شود.
- **اسکن چهارمرحله‌ای هیبرید:**
  1. **TCP Handshake:** حذف سریع نودهای غیرقابل‌دسترس با هم‌زمانی بالا.
  2. **Xray Proxy Ping & Jitter:** چند نمونه‌ی واقعی با پشتیبانی از پاسخ 204 و fallback چندمرحله‌ای.
  3. **Payload Download + Upload:** دانلود و آپلود واقعی با داده‌ی تصادفی غیرقابل‌فشرده‌سازی، بررسی کد وضعیت HTTP و نگهبان توقف mid-stream.
  4. **Browser Check:** دریافت یک صفحه‌ی HTML واقعی از طریق نود برای رد کردن صفحه‌های بلاک/جعل‌شده DPI.
- **وضعیت و تلمتری نود:** verdict جداگانه‌ی `operational / unstable / choked / dead`، مرحله‌ی شکست، تعداد probe موفق، و امتیاز عملیاتی ۰–۱۰۰ برای رتبه‌بندی.
- **گزارش تشخیصی/باگ:** خروجی JSON و متن با ماسک‌کردن اعتبارنامه‌ها و IP عمومی، هیستوگرام شکست و قیف چهارمرحله‌ای؛ قابل کپی یا اشتراک‌گذاری.
- **پنل تحلیل و نمودار تأخیر:** نمایش آمار کامل، نمودار توزیع پینگ، جستجو و فیلتر وضعیت، و کپی/خروجی گرفتن به فرمت URI یا Base64.

</div>

## Release signing & versioning

The release workflow keeps **one permanent signing key** so every new APK is
installed as an update of the previous one.

- **Certificate SHA-256:**
  `4ffa6e32453e51c8158c5c6f0a65f24db4435056e773b430a4e89e17c50c28cb`
  (`CN=SHEN Hybrid Scanner, O=SHEN, C=IR`)
- The four signing secrets — `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`,
  `KEY_PASSWORD`, `KEY_ALIAS` — must **never** be deleted or rotated.
- If `KEYSTORE_BASE64` is missing, the workflow **fails instead of generating
  a new key**. A new key is only created when a maintainer manually runs the
  workflow with `bootstrap_signing=true`, and that is intended solely for a
  brand-new app.
- After every build, the certificate inside the APK is compared with the
  pinned SHA-256 above. A mismatch aborts the release before upload.
- `GH_PAT` (classic `repo` scope, or fine-grained *Secrets: Read and write*)
  is only needed for the one-time bootstrap.

Versioning rules:

- `versionName` follows `vMAJOR.MINOR.PATCH`; every release increments the
  final number: `v1.0.9` → `v1.0.10` → `v1.0.11` → …
- `versionCode` is derived from the same numbers as
  `MAJOR*1,000,000 + MINOR*1,000 + PATCH` (e.g. `v1.0.10` → `1000010`), so it
  keeps increasing even if the workflow is renamed or its run counter resets.
- A version that would not be strictly newer than the latest `v*` tag is
  rejected before building, preventing downgrade APKs.
- Every push to `main` or to a `v*` tag creates a GitHub Release containing
  the signed APK and its SHA-256 checksum.

<div align="center">
  <strong>☬ Exclusive SHΞN™ Made</strong>
</div>
