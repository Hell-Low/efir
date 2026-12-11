<div align="center">

# 📡 Эфир — Децентрализованный P2P-мессенджер

**Каждый клиент — это сервер · E2EE-шифрование и Mesh-VPN без облачных серверов**

![Android](https://img.shields.io/badge/Android-7.0%2B%20(API%2024%2B)-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![Security](https://img.shields.io/badge/E2EE-ECDH%20P--256%20%2B%20AES--256--GCM-00BFA5?style=for-the-badge)
![Version](https://img.shields.io/badge/Version-v1.3.0-1E88E5?style=for-the-badge)

</div>

---

**«Эфир»** — автономный P2P-мессенджер для Android без регистрации, номеров телефонов и центральных серверов. Каждое устройство само выступает узлом сети, хранит историю локально и связывается с собеседниками напрямую.

## ✨ Главное

- **Сеть без серверов:** автопоиск по Wi-Fi (NSD + UDP), **Wi-Fi Direct** без роутера, **Mesh-VPN** через интернет (`STUN` + UDP hole punching + relay) и подключение по **QR-коду**.
- **Сквозное шифрование (E2EE):** индивидуальные ключи **ECDH P-256 + AES-256-GCM** для переписки, файлов и звонков в реальном времени, плюс сверка 12-значного кода безопасности.
- **Чаты, группы и медиа:** текстовые и голосовые сообщения (AAC), фото, GIF, видео, файлы до 25 МБ и групповые P2P-комнаты с локальной историей (Room DB).
- **Звонки и автообновления:** аудио/видеозвонки по UDP с переключением камеры, фоновый сервис и автообновление из GitHub Releases.

---

## 📚 Документация (Wiki)

Подробные руководства вынесены в раздел **Wiki** (также доступны в папке [`wiki/`](wiki/Home.md)):

| Раздел | О чём внутри |
| :--- | :--- |
| **[🏠 Главная Wiki](wiki/Home.md)** | Обзор проекта и быстрая навигация |
| **[🧭 Быстрый старт и сеть](wiki/Getting-Started.md)** | Wi-Fi, Wi-Fi Direct, Mesh-VPN, QR-коды, чаты и группы |
| **[🔐 Безопасность и E2EE](wiki/Security-and-E2EE.md)** | Криптография `ECDH + AES-256-GCM`, код безопасности и разрешения |
| **[🏗️ Архитектура и сборка](wiki/Architecture-and-Stack.md)** | Модули, стек технологий и устройство CI/CD |
| **[📝 История версий](wiki/Changelog.md)** | Полный список изменений от `v1.0.0` до `v1.3.0` |

> [!TIP]
> Чтобы включить вкладку **Wiki** в интерфейсе GitHub: откройте **Settings → Features → Wiki**, затем перейдите во вкладку **Wiki** и нажмите **Create the first page** (один раз). После этого GitHub Action [`.github/workflows/sync-wiki.yml`](.github/workflows/sync-wiki.yml) будет автоматически обновлять Wiki из папки `wiki/`.

---

## 🚀 Быстрая сборка

```bash
# Сборка Debug APK
./gradlew :app:assembleDebug

# Запуск модульных тестов
./gradlew :app:testDebugUnitTest
```
