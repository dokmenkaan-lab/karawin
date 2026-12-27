# KARA-WIN

Android cihazlarda Windows (`.exe`) programlarını **Box64 + Wine + proot** altyapısıyla yönetmek ve çalıştırmak için geliştirilmiş açık kaynaklı, kutucuksuz, saf siyah-beyaz Android uygulaması.

- **Web Sitesi (Ücretsiz / GitHub Pages):** https://dokmenkaan-lab.github.io/karawin/
- **Doğrudan APK İndir:** https://dokmenkaan-lab.github.io/karawin/karawin-v1.0.0.apk

## Özellikler

- **PE32 / PE32+ İkili Analiz (`PeParser.kt`):** Seçilen `.exe` dosyasının mimarisini (`x86`, `x86_64`, `ARM64`), alt sistemini (`GUI` / `Konsol`), giriş noktasını ve içe aktarılan DLL listesini (`d3d11.dll`, `kernel32.dll`, `user32.dll` vb.) okur.
- **Konteyner Yapılandırması (`ContainerConfig.kt`):** Windows sürümü (`Windows 10 / 11 / 7`), Box64 Dynarec profili (`Performans / Uyumluluk / Kararlılık`), grafik arka ucu (`Turnip+DXVK / VirGL / LLVMpipe`) ve ekran çözünürlüğü ayarlarını saklar.
- **Çalıştırma Motoru (`RuntimeEngine.kt`):** `.tar` / `.tar.gz` formatındaki `proot + box64 + wine` kök sistemini (rootfs) içe aktarır, `WINEPREFIX` ortamını hazırlar ve programı canlı çıktı günlüğüyle başlatır.
- **Saf Kara / Beyaz Tasarım:** Kutucuk yok, kart yok, gölge yok — yalnızca `#000000` ve `#FFFFFF`.

## Derleme

```bash
gradle testDebugUnitTest assembleDebug
```

Çıktı APK: `app/build/outputs/apk/debug/app-debug.apk`

## Lisans

MIT
