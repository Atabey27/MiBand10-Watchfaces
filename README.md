# MiBand10-Watchfaces (Xiaomi Smart Band 10 Tema & Kadran Yöneticisi)

Open-source Android **Mi Band 10 Watchfaces** manager & `.bin` / `.face` installer for **Xiaomi Smart Band 10** — built with Kotlin & Jetpack Compose (Material 3 Dark OLED).

**Xiaomi Smart Band 10** için açık kaynaklı **Mi Band 10 Tema / Kadran Yöneticisi** (Android APK). Mi Fitness bağlantısını beklemeye gerek kalmadan bilekliğe bağlanıp yüklü temaları önizlemeleriyle görebilir, değiştirebilir, silebilir ve yeni `.bin` / `.face` kadranları yükleyebilirsiniz.

---

## Download / İndir (APK)

- **[Download Latest APK / En Son APK'yı İndir (Releases → v1.8.2)](https://github.com/Atabey27/MiBand10-Watchfaces/releases/latest)**

---

## Key Features (EN)

- **Online Watchfaces Browser (`AmazfitWatchFaces` + `GitHub Community` + `Direct Link`):**
  - **AmazfitWatchFaces Native Card Grid:** Renders Mi Band 10 watchfaces (`package=bin`) in a clean ad-free 2-column native card grid with real previews, search, Fresh/Top/Updated/Random filters, pagination, 1-tap `.bin` download & band flashing, plus a toggleable cleaned-up web view.
  - **GitHub Community Catalog:** Discovers 65+ verified open-source Mi Band 10 `.bin`/`.face` watchfaces with automatic embedded `212×520` preview decoding and disk caching.
  - **Direct URL Installer:** Paste any `.bin`/`.face` link to download, validate, add to library, or flash straight to the band.
- **ZIP Export with Visual Previews:** Export installed band watchfaces and/or local library items as a `.zip` archive containing `.bin` files alongside `212×520` `.png` previews, a contact-sheet catalog image (`onizleme_katalogu.png`), `index.html`, and `manifest.json` — via Save As (SAF) or Android Share.
- **Dual-Transport Connection (`SPPv2` + `BLE GATT`):** Priority RFCOMM `0x1101` / Channel 5 with watchdog timeouts and automatic `BLE GATT` (`0000fe95`) fallback.
- **In-App Xiaomi Cloud AuthKey Fetcher:** Automatically fetches your 32-hex AuthKey (`sid=miothealth`) with SMS/Email 2FA and full-screen WebView support. Passwords are never saved or logged.
- **Official Android Companion & 0ms Sniper Mode:** Uses `CompanionDeviceManager` + `CompanionDeviceService` with 15s keep-alive and 250ms ACL reclaim guard.
- **Real `.bin` / `.face` Preview Engine:** Decodes native `5AA521E0` (`RLE32` & `RLE8`) `212×520` previews on-device, bundles 22 preview thumbnails, and supports custom gallery preview assignment.
- **Duplicate Watchface Badge:** Flags library items already installed or active on the band.
- **6-Step Guided Setup Wizard:** Walks new users through permissions, pairing, AuthKey, Companion approval, Mi Fitness release, and connection with live checks.

---

## Özellikler (TR)

- **Çevrimiçi Temalar (`AmazfitWatchFaces` + `GitHub Topluluk` + `Doğrudan Link`):**
  - **AmazfitWatchFaces Yerel Kart Izgarası:** Mi Band 10 temalarını (`package=bin`) reklamsız ve kar efektsiz 2 sütunlu yerel kartlarda gerçek önizlemeleriyle listeler; arama, Yeni/Popüler/Güncel/Rastgele filtreleri, sayfa geçişi, tek tıkla `.bin` indirme / bilekliğe gönderme ve isteğe bağlı temizlenmiş web görünümü sunar.
  - **GitHub Topluluk Kataloğu:** 65+ açık kaynak Mi Band 10 `.bin`/`.face` temasını otomatik gömülü `212×520` önizleme çözme ve disk önbelleğiyle getirir.
  - **Doğrudan Link ile Yükleme:** Herhangi bir `.bin`/`.face` URL'sini indirip doğrulayarak kütüphaneye ekler veya doğrudan bilekliğe gönderir.
- **Önizleme Resimli ZIP Dışa Aktarma:**
  - Bileklikteki ve/veya kütüphanedeki temaları `.bin` + `212×520` `.png` önizleme resimleri, toplu katalog görseli (`onizleme_katalogu.png`), `index.html` ve `manifest.json` ile birlikte `.zip` olarak **Kaydet (SAF)** veya **Paylaş** seçenekleriyle dışa aktarır.
- **Çift Taşıyıcı Bağlantı (SPPv2 + BLE GATT):**
  - Bluetooth Classic RFCOMM / `SPPv2` (`0x1101` ve Kanal 5 öncelikli, zaman aşımı korumalı).
  - Otomatik **BLE GATT** (`0000fe95`, V2 `005e`/`005f` ve V1 `0051`/`0052`) desteği.
- **Otomatik Xiaomi AuthKey Alma:**
  - Uygulama içinden Xiaomi hesabınızla (`sid=miothealth`) 32 haneli AuthKey otomatik çekilir.
  - 2FA doğrulama (SMS / E-posta + tam ekran resmi WebView desteği) ve captcha desteği mevcuttur.
  - **Gizlilik:** Şifreniz, telefon numaranız ve oturum çerezleriniz hiçbir yere kaydedilmez veya loglanmaz; yalnızca doğrudan Xiaomi'nin resmi HTTPS sunucularına gider.
- **Resmi Android Eşlikçi & Pusu Modu:**
  - Resmi `CompanionDeviceManager` + `CompanionDeviceService` desteği ile işletim sistemi düzeyinde öncelik.
  - **Hat Kapma Pususu (0ms):** Bluetooth açıldığında veya bileklik ACL bağlandığında Mi Fitness'ten önce `0x1101` / Kanal 5 bağlantısını yakalar.
  - Bağlantı sonrası **15 sn Keep-Alive** ve **250 ms ACL geri alma** koruması.
  - Kurulu tüm Xiaomi sağlık paketlerini (`com.xiaomi.wearable`, `com.mi.health`, `com.xiaomi.hm.health`) ayrı ayrı algılar.
- **Gerçek Tema Önizleme Motoru:**
  - `.bin` / `.face` dosyalarının içindeki `5AA521E0` sıkıştırmalı `212×520` önizleme görsellerini (`RLE32` BGRA & `RLE8` paletli) doğrudan cihazda çözer.
  - 22 hazır Band 10 kadran önizlemesi gömülüdür; diğer/stok temalar için galeriden özel önizleme resmi atanabilir.
  - Tam boy (`160×392 dp`) pill çerçeveli önizleme penceresi ve çoklu `.bin` / `.face` dosya seçimi.
- **Kütüphane Eşleşme Uyarısı:**
  - Kütüphanenizdeki bir tema bileklikte zaten yüklüyse sarı **⚠️ Bileklikte zaten yüklü** veya yeşil **✅ Bileklikte aktif yüklü** rozeti gösterilir.
- **6 Adımlı Yönlendirmeli Bağlantı Sihirbazı:**
  - Uygulamayı ilk kez kuran kullanıcıları izinler, cihaz seçimi, AuthKey, Eşlikçi Yetkisi, Mi Fitness ayarı ve bağlantı adımlarında canlı ✅ kontrolleriyle yönlendirir.
  - Üst bardaki **🧭 Rehber** düğmesiyle her an tekrar açılabilir.

---

## Hızlı Kurulum ve Bağlantı

1. [Releases](https://github.com/Atabey27/MiBand10-Watchfaces/releases/latest) sayfasından APK dosyasını indirip kurun.
2. İlk açılışta otomatik açılan **6 adımlı Bağlantı Sihirbazı**nı takip edin:
   1. Bluetooth/Bildirim iznini verin ve pil korumasını kapatın.
   2. Eşleşmiş **Xiaomi Smart Band 10** bilekliğinizi seçin.
   3. **Xiaomi Hesabıyla Otomatik AuthKey Al** ile 32 haneli anahtarınızı alın (veya elinizdekini yapıştırın).
   4. **Resmi Eşlikçi Yetkisi Al** onayını verin.
   5. HyperOS/Android'de Mi Fitness hattı tutuyorsa **İzinler → Yakındaki cihazlar → İzin verme** ve **Durdurmaya zorla** yapın.
   6. **🎯 Hat Kapma Pususuyla Bağlan** düğmesine basın (gerekirse Bluetooth'u kapatıp 3 sn sonra açın).

---

## Build from Source / Kaynaktan Derleme

Requirements / Gereksinimler: **JDK 17**, **Android SDK 35**, **Gradle 8.14+** (wrapper included).

```bash
git clone https://github.com/Atabey27/MiBand10-Watchfaces.git
cd MiBand10-Watchfaces
./gradlew assembleDebug
```

Windows PowerShell:

```powershell
.\gradlew.bat assembleDebug
```

APK output / Çıktı: `app/build/outputs/apk/debug/app-debug.apk`

Unit tests / Birim testleri:

```bash
./gradlew testDebugUnitTest
```

---

## Lisans / License

Bu proje **MIT Lisansı** ile lisanslanmıştır — detaylar için [LICENSE](LICENSE) dosyasına bakın.
