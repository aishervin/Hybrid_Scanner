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

---

## GitHub Actions Signed APK & Release

The repository includes `.github/workflows/android-release.yml` to build, sign, checksum, and publish a release APK automatically:

1. Push a tag (e.g. `git tag v1.0.0 && git push origin v1.0.0`) or trigger **Actions → Build & Release Signed Android APK → Run workflow**.
2. To sign with your own release keystore, configure these repository secrets under **Settings → Secrets and variables → Actions**:
   - `KEYSTORE_BASE64`: Base64-encoded `.jks` / `.keystore` file (`base64 -w0 release.keystore`)
   - `KEYSTORE_PASSWORD`: Keystore password
   - `KEY_ALIAS`: Signing key alias
   - `KEY_PASSWORD`: Key password
3. If `KEYSTORE_BASE64` is omitted, the workflow generates a CI keystore automatically so artifacts and releases still succeed.

---

<div align="center">
  <strong>☬ Exclusive SHΞN™ Made</strong>
</div>
