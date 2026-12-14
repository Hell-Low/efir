# 🏗️ Архитектура, стек и сборка

## Структура модулей (`app/src/main/java/com/example/`)

```text
app/src/main/java/com/example/
├── MainActivity.kt                   # Навигация (Чаты / Сеть / Чат), разрешения, FileProvider, оверлеи
├── audio/
│   ├── VoiceCallEngine.kt            # UDP-движок аудио (16 кГц PCM) и видеозвонков (мультиплексирование + AES-GCM)
│   └── VoiceNoteRecorder.kt          # Запись голосовых сообщений AAC (.m4a)
├── data/
│   ├── LocalDatabase.kt              # Room DB v2 (сообщения с индексом peerId+timestamp, контакты, группы)
│   └── LocalChatRepository.kt        # Слой локального хранения истории на устройстве
├── model/
│   └── P2pModels.kt                  # Модели и пакеты (HELLO, KEY_EXCHANGE, ENC, TEXT, MEDIA_*, GROUP_*, CALL_*)
├── p2p/
│   ├── P2pNodeEngine.kt              # Ядро узла: TCP-сервер, маршрутизация, группы, чанки медиа
│   ├── PeerE2eeCrypto.kt             # E2EE-модуль: ECDH (P-256), деривация ключей, AES-256-GCM, fingerprint
│   ├── P2pDiscoveryManager.kt        # NSD (mDNS) с очередью резолва + UDP-поиск в локальной сети
│   ├── WifiDirectManager.kt          # Интеграция с Wi-Fi Direct (Android P2P API)
│   ├── MediaTransferHelper.kt        # Подготовка и сборка фото, GIF, видео, аудио и файлов до 25 МБ
│   ├── QrCodeHelper.kt               # Генерация и YUV-распознавание QR-кодов (ZXing)
│   ├── EtherNodeForegroundService.kt # Фоновая служба P2P-узла
│   └── EtherNotificationHelper.kt    # Каналы и уведомления о сообщениях и звонках
├── vpn/
│   ├── EtherMeshVpnService.kt        # Android VpnService для виртуальной 10.77.x.y подсети
│   ├── MeshTunnelEngine.kt           # UDP-туннель, STUN, hole punching, фрагментация и relay
│   ├── MeshCrypto.kt                 # AES-256 шифрование Mesh-туннеля
│   └── StunClient.kt                 # Определение внешнего IP:port (RFC 5389)
├── update/
│   ├── GitHubUpdateChecker.kt        # Автопроверка обновлений из GitHub Releases
│   └── ChangelogData.kt              # Встроенный журнал версий
└── ui/
    ├── EtherViewModel.kt             # StateFlow-управление состоянием узла и чатов
    └── screens/                      # Jetpack Compose Material 3 экраны (Chats, Peers, Chat, Call, QR, Changelog)
```

---

## Технологический стек

| Категория | Технологии |
| :--- | :--- |
| **Язык и UI** | Kotlin, Jetpack Compose, Material Design 3, Navigation Compose |
| **Асинхронность** | Kotlin Coroutines & `StateFlow` / `SharedFlow` |
| **Криптография** | Java JCA (`EC secp256r1`, `ECDH`, `AES/GCM/NoPadding`, `SHA-256`) |
| **Сеть и P2P** | Java Sockets (TCP/UDP), NSD, Wi-Fi Direct, `VpnService`, STUN (RFC 5389) |
| **Локальное хранилище** | Room Database (`2.7.0`) + KSP (`2.3.14`) |
| **Камера и QR** | CameraX (`1.5.0`) + ZXing Core (`3.5.3`) |
| **Медиа** | Coil (`2.7.0`), `MediaRecorder` (AAC), `MediaPlayer`, `AudioRecord` / `AudioTrack` |
| **Сборка и CI** | Gradle Kotlin DSL (`9.3.1`), JDK 21, GitHub Actions |

---

## Сборка и автообновления (CI/CD)

### Автосборка APK на GitHub Actions
Workflow [`.github/workflows/build-apk.yml`](../.github/workflows/build-apk.yml) при каждом пуше:
1. Настраивает **JDK 21** и **Gradle 9.3.1**.
2. Подключает ключ подписи:
   - Если в **GitHub Secrets** заданы `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD` и `RELEASE_KEY_PASSWORD`, декодирует приватный `my-upload-key.jks` (алиас `upload`) и собирает **Release APK** (`:app:assembleRelease`).
   - Иначе использует постоянный ключ из `debug.keystore.base64` -> `debug.keystore` и собирает **Debug APK** (`:app:assembleDebug`).
3. Передаёт параметры сборки:
   - `-PetherGithubRepo=${{ github.repository }}`
   - `-PetherBuildNumber=${{ github.run_number }}`
   - Версия формируется автоматически как `1.3.<run_number>` (`versionCode = 1000 + run_number`).
4. Проверяет отпечаток подписи через `apksigner`, удаляет старые `.apk` вложения и публикует файл `ether-p2p-v1.3.<run_number>.apk` (или `-release.apk`) в GitHub Release с тегом `latest-apk`.

### Локальные команды разработки
```bash
# Сборка Debug APK
./gradlew :app:assembleDebug

# Запуск модульных тестов (сеть, STUN, коды, E2EE-криптография)
./gradlew :app:testDebugUnitTest
```
