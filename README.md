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

**Hybrid Scanner** یک اپلیکیشن بومی اندروید (Kotlin + Jetpack Compose) برای استخراج، امتیازدهی، فیلترینگ و آزمایش سه‌مرحله‌ای کانفیگ‌های **V2Ray / Xray** با هسته‌ی واقعی **libXray** درون برنامه است — بدون نیاز به Termux یا سرور محلی.

### ویژگی‌ها
- **استخراج و فیلتر هوشمند (SPLITTΞR):** دریافت موازی از آدرس‌های اشتراک، متن خام، Base64، Clash YAML، JSON یا فایل متنی (با مخزن پیش‌فرض ۵۶+ سورس)، امتیازدهی، حذف موارد تکراری و اعمال Remark دلخواه.
- **پشتیبانی پروتکل‌ها و ترنسپورت‌ها:** VLESS، VMess، Trojan، Shadowsocks (با پشتیبانی TLS، Reality، WS، gRPC، TCP، HTTPUpgrade، SplitHTTP/XHTTP، H2، QUIC، mKCP).
- **اسکن سه‌مرحله‌ای هیبرید:**
  1. **TCP Handshake:** حذف سریع نودهای غیرقابل‌دسترس با هم‌زمانی بالا.
  2. **Xray Proxy Ping & Jitter:** سنجش تأخیر واقعی و جیتر از طریق هسته‌ی Xray با درخواست HTTP واقعی (نه 204 خالی).
  3. **Payload Download + Upload:** دریافت و ارسال واقعی داده با حجم کم و کنترل‌شده روی پروکسی؛ فقط نودهایی که هر دو مسیر دانلود و آپلود را کامل کنند **Verified** می‌شوند.
- **پنل تحلیل و نمودار تأخیر:** نمایش آمار کامل، نمودار توزیع پینگ، جستجو و فیلتر وضعیت، و کپی/خروجی گرفتن به فرمت URI یا Base64.

</div>

## Release signing (one-time setup)

The release workflow keeps **one permanent signing key** so every new APK is
installed as an update of the previous one:

1. Add a repository secret named `GH_PAT` containing a token with
   **Secrets: write** permission (classic PAT: `repo` scope; fine-grained PAT:
   repository access + *Secrets: Read and write*).
2. Run the **Build & Release Signed Android APK** workflow once. On that first
   run it generates a 2048-bit RSA keystore with random passwords and stores
   `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_PASSWORD` and `KEY_ALIAS` as
   repository secrets automatically.
3. All later runs read those secrets and sign with the **same** key. Never
   delete/rotate those four secrets, otherwise users will need to uninstall
   before updating.

If `GH_PAT` is absent the workflow still builds, but with a throwaway key and
a warning — updates will not work until the PAT is added.

`versionCode` is taken from the workflow run number and `versionName` from the
release tag, so each release is a proper update.

<div align="center">
  <strong>☬ Exclusive SHΞN™ Made</strong>
</div>
