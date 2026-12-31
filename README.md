# Band 10 Tema Hub

Open-source Android watchface manager for **Xiaomi Smart Band 10** built with Kotlin & Jetpack Compose (Material 3 Dark OLED).

**Xiaomi Smart Band 10** için açık kaynaklı, modern Android tema yöneticisi. Mi Fitness bağlantısını beklemeye gerek kalmadan bilekliğe bağlanıp yüklü temaları önizlemeleriyle görebilir, değiştirebilir, silebilir ve yeni `.bin` / `.face` temaları yükleyebilirsiniz.

---

## İndir (APK)

Son sürümü doğrudan GitHub Releases üzerinden indirin:

**[En Son APK'yı İndir (Releases → v1.5.1)](https://github.com/Atabey27/Band10-Tema-Hub/releases/latest)**

---

## Özellikler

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

1. [Releases](https://github.com/Atabey27/Band10-Tema-Hub/releases/latest) sayfasından APK dosyasını indirip kurun.
2. İlk açılışta otomatik açılan **6 adımlı Bağlantı Sihirbazı**nı takip edin:
   1. Bluetooth/Bildirim iznini verin ve pil korumasını kapatın.
   2. Eşleşmiş **Xiaomi Smart Band 10** bilekliğinizi seçin.
   3. **Xiaomi Hesabıyla Otomatik AuthKey Al** ile 32 haneli anahtarınızı alın (veya elinizdekini yapıştırın).
   4. **Resmi Eşlikçi Yetkisi Al** onayını verin.
   5. HyperOS/Android'de Mi Fitness hattı tutuyorsa **İzinler → Yakındaki cihazlar → İzin verme** ve **Durdurmaya zorla** yapın.
   6. **🎯 Hat Kapma Pususuyla Bağlan** düğmesine basın (gerekirse Bluetooth'u kapatıp 3 sn sonra açın).

---

## Kaynaktan Derleme

Gereksinimler: **JDK 17**, **Android SDK 35**, **Gradle 8.14+** (wrapper repoda mevcuttur).

```bash
git clone https://github.com/Atabey27/Band10-Tema-Hub.git
cd Band10-Tema-Hub
./gradlew assembleDebug
```

Windows PowerShell:

```powershell
.\gradlew.bat assembleDebug
```

Çıktı APK: `app/build/outputs/apk/debug/app-debug.apk`

Birim testlerini çalıştırmak için:

```bash
./gradlew testDebugUnitTest
```

---

## Proje Yapısı

```text
app/src/main/java/com/band10tema/hub/
├── MainActivity.kt                  # İzinler, CompanionDeviceManager, dosya/resim seçici
├── bt/
│   ├── BandCompanionService.kt      # Resmi Android CompanionDeviceService
│   ├── BandConnectionService.kt     # ForegroundService, 0ms Pusu, ACL geri alma
│   ├── BandSessionManager.kt        # Durum yönetimi, kütüphane, sihirbaz mantığı
│   ├── WatchfacePreviewStore.kt     # Önizleme önbelleği + gömülü varlık yükleyici
│   └── XiaomiBandClient.kt          # Çift taşıyıcı SPPv2/v1 + BLE GATT istemcisi
├── cloud/
│   ├── XiaomiCloudAuthClient.kt     # Xiaomi Cloud AuthKey & 2FA istemcisi
│   └── XiaomiCloudCrypto.kt         # RC4-drop[1024] & imza yardımcıları
├── protocol/
│   ├── BleV1Codec.kt                # BLE V1 çerçeveleme
│   ├── WatchfaceParser.kt           # .bin / .face başlık doğrulayıcı
│   ├── WatchfacePreviewDecoder.kt   # 5AA521E0 RLE32/RLE8 önizleme çözücü
│   ├── XiaomiCrypto.kt              # HMAC-SHA256, AES-128-CCM, AES-CTR, CRC
│   ├── XiaomiProtobuf.kt            # Sıfır bağımlılıklı Proto2 codec
│   └── XiaomiSppFraming.kt          # SPPv1 & SPPv2 çerçeveleme + Go-Back-N penceresi
└── ui/
    ├── Band10AppScreen.kt           # Ana ekran, tema listesi, yükleme ve günlük sekmeleri
    ├── CloudAuthDialog.kt           # Xiaomi giriş / 2FA / tam ekran WebView diyaloğu
    ├── OnboardingWizardDialog.kt    # 6 adımlı yönlendirmeli kurulum sihirbazı
    └── Theme.kt                     # Material 3 Dark OLED tema
```

---

## Lisans

Bu proje **MIT Lisansı** ile lisanslanmıştır — detaylar için [LICENSE](LICENSE) dosyasına bakın.
