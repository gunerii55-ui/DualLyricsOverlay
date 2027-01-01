# DualLyrics Overlay (Android)

YouTube Music çalarken diğer uygulamaların üzerinde **tamamen şeffaf**, yumuşak koyu haleli, sürüklenebilir, sabitlenebilir ve boyutuna göre **Sadece Türkçe** veya **İngilizce + Türkçe** akan çift altyazı uygulaması.

## Özellikler
- **Evrensel MediaSession Algılama:** Resmi YouTube Music (`com.google.android.apps.youtube.music`) öncelikli anlık şarkı ve milisaniyelik süre takibi.
- **Doğal / Deyimsel Çeviri + Çevrimdışı Önbellek:** `LRCLIB` üzerinden zaman damgalı sözleri çeker; tüm şarkıyı tek pakette Gemini Flash (`thinkingBudget: 0` ile düşük gecikme) modeline gönderip deyimsel Türkçeye çevirir ve SQLite önbelleğine kaydeder. Türkçe şarkılarda çeviri atlanır.
- **Hayalet Mod & Akıllı Boyutlandırma:** Kilitsizken tek parmakla taşı, iki parmakla veya `−` / `＋` ile boyutlandır; küçültünce (`< 0.85x`) otomatik sadece Türkçe tek satıra düşer. `Sabitle` dediğinde arka plan ve düğmeler tamamen kaybolur, dokunmalar arkadaki uygulamaya geçer.
- **Bulutta Derleme:** APK, GitHub Actions üzerinde otomatik derlenir ve birim testlerinden geçirilir.
