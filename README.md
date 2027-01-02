# DualLyrics Overlay (Android) — v2.2.0

YouTube Music çalarken otomatik açılan, durduğunda kendiliğinden gizlenen, diğer uygulamaların üzerinde **tamamen şeffaf**, yumuşak koyu haleli, sürüklenebilir, kenara gizlenebilir ve boyutuna göre **Sadece Türkçe** veya **İngilizce + Türkçe** akan çift altyazı uygulaması.

## v2.2.0 Yenilikler
- **Otomatik Açıl / Otomatik Gizlen:** YouTube Music çalmaya başladığında dokunmadan otomatik açılır (Instagram, TikTok, normal YouTube gibi uygulamaları yok sayar). Müzik durduğunda `1sn` sonra (ayarlanabilir: `1 / 2 / 4sn`) ekranda hiçbir piksel kalmadan tamamen gizlenir; `25sn` boşta kalırsa servis de kapanıp bildirimi temizler ve sonraki çalmada tekrar otomatik açılır.
- **Doğrudan Sürükle-Kapat & Dokun-Boyutlandır:** Altyazı dururken etrafında çerçeve/ikon görünmez. İstediğin an doğrudan tutup alta `✕` ile kapatabilir, sağa/sola atıp kenara gizleyebilir veya **tek dokunuşla** 8 yönlü boyutlandırma tutamaçlarını açabilirsin (3.5sn sonra kendiliğinden kaybolur).
- **Akıcı Satır Geçişleri & Sonraki Satır Önizleme:** Her söz değişiminde yumuşak yukarı kayarak geçiş ve ayarlardan açılabilen soluk sonraki satır önizlemesi.
- **Kısa & Dengeli Çeviri + Pil Kısıtlaması Kısayolu:** Gemini çeviri istemi satırları daha özlü ve altyazıya uygun tutar; arka planda öldürülmemesi için ayarlara koşullu *"Pil Kısıtlamasını Kaldır"* satırı eklendi.

## Önceki Özellikler (v2.0 – v2.1)
- **Şeffaf İç Alan & 8 Yönlü Boyutlandırma:** 4 köşe + 4 kenardan her yöne serbest boyutlandırma (`< 0.85x` otomatik sade TR modu).
- **Paralel Söz Motoru (20/20):** LRCLIB + YouTube Music InnerTube (ilk 3 `videoId`) paralel sorgulama, kanal yüklemesi (`netd müzik`, `DMC`, `Poll Production`) ayrıştırması, Türkçe etiket temizliği ve düz söz zamanlama yedeği.
- **Uygulama İçi Güncelleme:** Aynı kalıcı `CN=DualLyrics` imzasıyla izinler ve ayarlar silinmeden tek dokunuşla üzerine (`in-place`) güncellenir (`gunerii55-ui/DualLyricsOverlay` GitHub Releases).
