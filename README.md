# DualLyrics Overlay (Android) — v2.0

YouTube Music çalarken diğer uygulamaların üzerinde **tamamen şeffaf**, yumuşak koyu haleli, sürüklenebilir, kenara gizlenebilir ve boyutuna göre **Sadece Türkçe** veya **İngilizce + Türkçe** akan çift altyazı uygulaması.

## v2.0 Yenilikler & Özellikler
- **3 Katmanlı Söz Motoru:** `LRCLIB` çoklu eşleşme → **YouTube Music InnerTube** zaman damgalı sözler → düz söz zamanlama yedeği. Türkçe ve düet şarkılarda yüksek doğruluk.
- **Doğal / Deyimsel Çeviri + Çevrimdışı Önbellek:** Şarkının tamamını tek pakette Gemini Flash ile deyimsel Türkçeye çevirir ve SQLite önbelleğine kaydeder. Türkçe şarkılarda çeviri atlanır.
- **Yeni Hareket & PiP Kontrolleri:** Kenar tutamaçlarıyla sabit karşı-kenarlı boyutlandırma (`< 0.85x` otomatik sade TR modu), mıknatıslı merkez hizalama, sağ/sol kenara atıp **PiP sekmesi** olarak gizleme, alt-merkez `✕` hedefiyle tek hamlede kapatma ve köşedeki küçük kilit simgesiyle **Hayalet Mod**.
- **Hızlı Ayarlar Kutucuğu (Quick Settings Tile):** Bildirim panelinden tek dokunuşla başlat, kilidi aç / ortaya çek veya durdur.
- **Sade Koyu Ayarlar Ekranı:** Çeviri rengi (5 renk), opaklık (`%50–100`), koyu hare (`Hafif / Dengeli / Güçlü`), altyazı modu (`Boyuta Göre / Çift Satır / Sadece TR`), duraklatınca gizleme süresi (`2 / 4 / 8sn`), senkron kayması (`±2.00sn`), kenardan çekince otomatik sabitleme, konumu ortalama ve Gemini API anahtarı yönetimi.

## Uygulama İçi Güncelleme
Uygulama açılışta `gunerii55-ui/DualLyricsOverlay` GitHub Releases üzerindeki en son `DualLyrics.apk` sürümünü otomatik kontrol eder. Yeni sürüm varsa ana ekranda tek dokunuşla indirip kurulum ekranını açar (gerekirse *Bilinmeyen kaynaklardan uygulama yükleme* iznini ister). İstersen **Ayarlar → Güncelleme** bölümünden manuel olarak da kontrol edebilirsin.

## Bulutta Derleme
APK ve birim testleri GitHub Actions üzerinde otomatik çalıştırılır; yeni sürümler GitHub Releases üzerinden yayınlanır.
