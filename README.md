# DualLyrics Overlay (Android) — v2.1.0

YouTube Music çalarken diğer uygulamaların üzerinde **tamamen şeffaf**, yumuşak koyu haleli, sürüklenebilir, kenara gizlenebilir ve boyutuna göre **Sadece Türkçe** veya **İngilizce + Türkçe** akan çift altyazı uygulaması.

## v2.1.0 Yenilikler
- **Şeffaf İç Alan & 8 Yönlü Boyutlandırma:** Düzenleme modunda iç alan artık tamamen şeffaf; 4 köşe ve 4 kenardan her yöne boyutlandırma yapılır (`< 0.85x` otomatik sade TR modu).
- **Yeni Sabitleme Deneyimi:** Kilit simgesi yerine üst-ortada küçük `✓` sabitleme düğmesi; sabitleyince veya duraklatınca altyazı kaybolmaz (*duraklatınca gizle* varsayılan olarak kapalı). Şarkı yüklenirken gerçek şarkı başlığı gösterilir.
- **Daha Güçlü Söz Eşleştirme (Paralel Motor):** `netd müzik`, `DMC`, `Poll Production` gibi kanal yüklemelerini ayırma, `(Akustik) / (Canlı) / | Official Video` temizliği, YouTube Music için ilk 3 aday `videoId` kontrolü ve LRCLIB + YouTube Music paralel sorgulama.
- **Otomatik Sürüm Kontrolü:** Uygulama öne geldiğinde en fazla 5 dakikada bir sessiz güncelleme kontrolü yapılır; zorla kapatıp açmaya gerek kalmaz.

## Önceki Özellikler (v2.0)
- **3 Katmanlı Söz Motoru & Deyimsel Çeviri:** LRCLIB → YouTube Music InnerTube → düz söz zamanlama yedeği; Gemini Flash ile doğal Türkçe çeviri ve çevrimdışı SQLite önbelleği.
- **PiP Kontrolleri & Quick Settings Tile:** Mıknatıslı merkez hizalama, kenara atıp PiP sekmesi olarak gizleme, alt-merkez `✕` ile kapatma ve bildirim paneli kutucuğu.
- **Sade Koyu Ayarlar:** Çeviri rengi (5 renk), opaklık (`%50–100`), koyu hare (`Hafif / Dengeli / Güçlü`), altyazı modu (`Boyuta Göre / Çift Satır / Sadece TR`), duraklatınca gizleme süresi (`2 / 4 / 8sn`), senkron kayması (`±2.00sn`), kenardan çekince otomatik sabitleme, konumu ortalama ve Gemini API anahtarı yönetimi.

## Uygulama İçi Güncelleme
Uygulama açılışta ve öne geldiğinde (5 dakikalık aralıkla) `gunerii55-ui/DualLyricsOverlay` GitHub Releases üzerindeki en son `DualLyrics.apk` sürümünü otomatik kontrol eder. **v2.1.0 ve sonrası**, aynı kalıcı `CN=DualLyrics` imzasıyla derlendiği için izinlerini veya ayarlarını kaybetmeden **tek dokunuşla üzerine (in-place)** güncellenir. İstersen **Ayarlar → Güncelleme** bölümünden manuel olarak da kontrol edebilirsin.

## Bulutta Derleme
APK ve birim testleri GitHub Actions üzerinde otomatik çalıştırılır; yeni sürümler GitHub Releases üzerinden yayınlanır.
