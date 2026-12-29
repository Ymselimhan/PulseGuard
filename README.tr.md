[🇬🇧 English](README.md) | [🇹🇷 Türkçe](README.tr.md)

# PulseGuard

![Sürüm](https://img.shields.io/badge/s%C3%BCr%C3%BCm-v1.5.1-red)
![Platform](https://img.shields.io/badge/platform-Wear%20OS%204%2F5%2F6%2F7%20%26%20Android-blue)
![Teknoloji](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-purple)

**PulseGuard**, **Wear OS** akıllı saatler (`:wear`) ve eşleştirilmiş **Android** telefonlar (`:mobile`) için geliştirilmiş çift modüllü bir acil durum güvenlik uygulamasıdır. Saatteki nabız ve hareket sensörlerini arka planda izleyerek sert düşme, uzun süreli hareketsizlikle birlikte nabız alınamaması veya kritik nabız değerleri gibi olası acil durumları algılar; kullanıcı geri sayımı iptal etmezse bağlı Android telefon üzerinden GPS konumlu acil durum SMS'i gönderir.

### `v1.5.1` Yenilikleri
- **Nova Watch Hub Köprüsü:** İmza korumalı `HubBridgeReceiver` ve çift yönlü `EmergencySender` ile birleşik **Nova Watch Hub** (`com.nova.watchhub`) telefon uygulaması üzerinden acil SMS, taze GPS, telemetri ve saat `ACK` dönüşü desteği.
- **Domain Telemetri İstemcisi:** Kendi sunucunuz için isteğe bağlı HTTPS `/verify` ve `/api/telemetry` nabız/durum aktarımı.

---

## Temel Özellikler

### Wear OS Saat Uygulaması (`:wear`)
- **Düşme ve Hareketsizlik Algılama:** İvmeölçer ile sert darbeleri (`>= 26 m/s²`) ve ardından gelen `15 saniyelik` hareketsizliği algılar; ayrıca uzun süreli sabit kalma durumlarını takip eder.
- **Pil Dostu Nabız Takibi:** Düşük gecikmeli bilekten çıkarma sensörü (`TYPE_LOW_LATENCY_OFFBODY_DETECT`) ve sensör kilitlenmelerini önleyen kısa periyodik PPG nabız ölçümleri (ölçüm başına `<= 10 sn`) ile pil tüketimini düşük tutar.
- **Acil Durum Tetikleme Koşulları:**
  - **Sert Düşme:** Yüksek darbe sonrası hareketsizlik tespiti.
  - **Nabız Alınamaması / Tepkisizlik:** Saat bilekteyken `>= 30 sn` hareketsiz kalınması ve art arda `2` uyanık nabız ölçümünün başarısız olması.
  - **Kritik Nabız:** Hareketsiz durumdayken art arda `2` ölçümde `< 40 BPM` veya `>= 165 BPM` nabız saptanması.
- **Sesli ve Titreşimli Geri Sayım Ekranı (`AlertActivity`):** Kilit ekranının üzerinde açılarak yüksek sesli alarm tonu (`STREAM_ALARM`) ve güçlü titreşim (`USAGE_ALARM`) ile `120 saniyelik` (test alarmlarında `15 saniyelik`) geri sayım başlatır.
- **Yanlışlıkla İptali Önleme:** Alarmı susturmak için `2.5 saniye` boyunca basılı tutma gerektirir; istem dışı dokunuşlarla iptal edilmesini engeller.
- **Otomatik Başlatma ve Güvenilir İletim:** Saat yeniden başlatıldığında takibi otomatik sürdürür (`BootReceiver`) ve Bluetooth bağlantısı kesikse Wearable Data Layer üzerinden acil durum sinyalini `5` defaya kadar yeniden dener.

### Android Telefon Eşlikçi Uygulaması (`:mobile`)
- **GPS Konumlu Otomatik Acil SMS:** Saatten gelen acil durum sinyalini yakalar (`EmergencyWearListenerService`) ve kayıtlı tüm kişilere kullanıcı adı, tetiklenme nedeni, saat bilgisi ve güncel/son bilinen GPS konum bağlantısını içeren çok parçalı SMS gönderir.
- **Rehberden Tek Dokunuşla Kişi Ekleme:** Telefon rehberinden tek dokunuşla acil durum kişisi seçebilir veya ad/numara bilgilerini manuel olarak ekleyebilirsiniz.
- **Bağlantı Kontrolü, Test SMS ve Olay Geçmişi:** Saatin canlı Bluetooth bağlantısını kontrol etme, telefondan anında **Test SMS** gönderme (veya saatten 15 saniyelik **Test Alarmı** başlatma) ve **Son Olaylar** geçmişini görüntüleme imkânı sunar.

---

## Gereksinimler

- **Akıllı Saat:** Nabız, bilekte algılama (off-body) ve ivmeölçer sensörlerine sahip **Wear OS 4, Wear OS 5 veya Wear OS 6** (`minSdk = 30`, `targetSdk = 36`).
- **Akıllı Telefon:** Saat ile eşleştirilmiş, Google Play Services / Wear OS bağlantısı aktif, hücresel SMS ve GPS/Konum özelliklerine sahip **Android 8.0+** (`minSdk = 26`, `targetSdk = 35`).
- **Kaynak Koddan Derleme Ortamı:**
  - JDK 17
  - Android SDK (Compile SDK 36)
  - Dahili Gradle Wrapper (`Gradle 9.7.1`, AGP `9.3.0`, Kotlin `2.2.10`)

---

## Sıfırdan Derleme ve Kurulum

1. **Depoyu klonlayın ve proje dizinine geçin:**
   ```bash
   git clone <depo-adresi>
   cd PulseGuard
   ```

2. **Android SDK yolunu tanımlayın** (ortam değişkeni olarak `ANDROID_HOME` tanımlı değilse):
   ```bash
   echo "sdk.dir=/path/to/Android/Sdk" > local.properties
   ```

3. **Wear OS ve Android için release APK dosyalarını derleyin:**
   ```bash
   ./gradlew assembleRelease
   ```
   Oluşturulan APK çıktıları şu dizinlerde yer alır:
   - Saat: `wear/build/outputs/apk/release/wear-release-unsigned.apk` (imzalama yapılandırıldıysa imzalı release APK)
   - Telefon: `mobile/build/outputs/apk/release/mobile-release-unsigned.apk`

   > **İpucu:** İmza anahtarı (keystore) yapılandırmadan hızlıca test kurulumu yapmak için `./gradlew assembleDebug` komutunu kullanabilirsiniz.

4. **ADB ile telefon ve saate kurulum yapın:**
   ```bash
   # Eşleştirilmiş Android telefona kurulum
   adb -s <telefon-cihaz-kimliği> install -r mobile/build/outputs/apk/debug/mobile-debug.apk

   # Wear OS saate kurulum (Wi-Fi / Bluetooth ADB hata ayıklama üzerinden)
   adb -s <saat-cihaz-kimliği> install -r wear/build/outputs/apk/debug/wear-debug.apk
   ```
   *(Release derlemelerini kurarken yukarıdaki yolları imzalı release APK yollarıyla değiştirin.)*

5. **İlk Kurulum Adımları:**
   - Android telefonda **PulseGuard** uygulamasını açın; **SMS**, **Konum** ve **Bildirim** izinlerini verin, adınızı girin ve en az bir acil durum kişisi ekleyin.
   - Wear OS saatte **PulseGuard** uygulamasını açın, **Takibi Başlat** seçeneğine dokunun ve istenen sağlık/nabız, arka plan sağlık verisi ve bildirim izinlerini onaylayın.

---

## Gerekli İzinler

### Wear OS Saat (`:wear`)
| İzin | Amaç |
| :--- | :--- |
| `BODY_SENSORS` / `health.READ_HEART_RATE` | Nabız sensörü verilerini okumak (API < 36 için `BODY_SENSORS`; Wear OS 6 / API 36+ için `READ_HEART_RATE`). |
| `BODY_SENSORS_BACKGROUND` / `health.READ_HEALTH_DATA_IN_BACKGROUND` | Ekran kapalıyken veya arka planda periyodik nabız kontrollerini sürdürmek. |
| `FOREGROUND_SERVICE` ve `FOREGROUND_SERVICE_HEALTH` | Sağlık izleme servisini kesintisiz ve güvenilir şekilde çalışır tutmak. |
| `POST_NOTIFICATIONS` ve `USE_FULL_SCREEN_INTENT` | İzleme durum bildirimini göstermek ve kilit ekranı üzerinde tam ekran geri sayım uyarısını başlatmak. |
| `VIBRATE` ve `WAKE_LOCK` | Güçlü alarm titreşimi üretmek ve sensör ölçümleri/uyarı sırasında işlemciyi kısa süreli uyanık tutmak. |
| `RECEIVE_BOOT_COMPLETED` | Saat yeniden başlatıldıktan sonra izleme servisini otomatik başlatmak. |

### Android Telefon (`:mobile`)
| İzin | Amaç |
| :--- | :--- |
| `SEND_SMS` | Kayıtlı kişilere otomatik acil durum ve test SMS'i göndermek. |
| `ACCESS_FINE_LOCATION` ve `ACCESS_COARSE_LOCATION` | Giden acil durum SMS mesajlarına güncel veya son bilinen GPS koordinatlarını eklemek. |
| `POST_NOTIFICATIONS` | Gönderilen veya başarısız olan acil durum SMS'leri için bildirim göstermek (Android 13+). |

---

## Tıbbi Sorumluluk Reddi (Disclaimer)

> **ÖNEMLİ:** PulseGuard onaylı bir tıbbi cihaz **değildir** ve herhangi bir hastalığı veya sağlık durumunu teşhis, tedavi veya önleme amacı taşımaz. Sensör doğruluğu, Bluetooth bağlantısı, pil tasarruf kısıtlamaları ve mobil operatör kapsama durumu algılama ve SMS iletimini etkileyebilir. Bu uygulamaya tek başına hayati güvenlik sistemi olarak güvenmeyin; hayati tehlike arz eden durumlarda daima doğrudan yerel acil yardım servislerine (112 vb.) başvurun.

---

## Sürüm

Güncel sürüm: **`v1.4.4`** (`versionCode = 10`)
