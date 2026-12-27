<div align="center">
  <img src="patches-bundle.png" width="104" alt="">
  <h1>Music Cleanup</h1>
  <p>33 патча для Яндекс Музыки, Погоды, Почты и Anixart на Android</p>
  <a href="https://morphe.software/add-source?github=sq-sw/morphe-patches"><img src="https://img.shields.io/badge/Добавить_в_Morphe_Manager-FFE252?style=for-the-badge&labelColor=141624" alt="Добавить в Morphe Manager"></a>
  <a href="https://github.com/sq-sw/morphe-patches/releases/latest"><img src="https://img.shields.io/github/v/release/sq-sw/morphe-patches?label=MPP&style=for-the-badge&color=343957" alt="Скачать MPP"></a>
  <p><a href="PATCHES.md">Все патчи</a> · <a href="CHANGELOG.md">Что нового</a> · <a href="BUILD.md">Сборка и тесты</a></p>
</div>

Music Cleanup скрывает рекламные блоки и ограничивает отправку аналитики. В приложениях Яндекса есть отдельные патчи сетевой приватности, обнаружения скриншотов и совместимости с другими приложениями Яндекса. В Anixart можно отдельно отключить рекламу и телеметрию.

## Установка

1. Установите [Morphe Manager](https://github.com/MorpheApp/morphe-manager/releases/latest) с Morphe Patcher 2.3.0 или новее. На телефоне нажмите **[Добавить источник](https://morphe.software/add-source?github=sq-sw/morphe-patches)** и подтвердите добавление. Через этот источник Manager сможет получать обновления.
2. Выберите приложение. Для Почты и Погоды нажмите **Загрузить оригинальный APK** и скачайте архив в браузере. Если выдача Morphe ведёт на другую версию, откройте нужную сборку по прямой ссылке ниже. Для Музыки надпись «Любая версия» относится только к поиску.
3. Откройте в Manager целый APKM или APKS, для Anixart выберите локальный APK. Извлекать `base.apk` и устанавливать оригинал не нужно.
4. Выберите патчи. В Почте, Погоде и Anixart включены все, в Музыке — 18 из 19. Чтобы увидеть окно о cookie в Музыке и ответить самостоятельно, отключите **Hide cookie consent screen**. Для предзагрузки меню Плюса включите **Expert mode → Prefetch Plus menu resources**.
5. Соберите и установите приложение. Для обновления поверх предыдущей модификации нужен тот же ключ подписи. Если потребуется удаление, сначала сохраните локальные данные.

<details>
<summary><b>Как добавить источник вручную или установить MPP без ссылки</b></summary>

В разделе источников Manager добавьте GitHub-репозиторий `sq-sw/morphe-patches` или укажите URL метаданных.

```text
https://raw.githubusercontent.com/sq-sw/morphe-patches/main/patches-bundle.json
```

Для разовой установки скачайте файл `patches-*.mpp` из [последнего релиза](https://github.com/sq-sw/morphe-patches/releases/latest) и откройте его в Manager.

</details>

### Почта и Погода в Morphe Manager

Обновите источник до **1.2.1** или новее. Используйте обычный браузер для загрузки файла и **Открыть APK** в Morphe для патчинга. Дополнительные приложения не требуются.

| Оригинал на APKMirror | Сборка | Вариант APKM |
| --- | --- | --- |
| [Почта 9.36.0](https://www.apkmirror.com/apk/direct-cursus-computer-systems-trading-llc/yandex-mail/yandex-mail-email-cloud-9-36-0-release/yandex-mail-email-cloud-9-36-0-3-android-apk-download/) | 129350 | `4arch_2dpi`, 117 686 985 байт |
| [Погода 26.12.31](https://www.apkmirror.com/apk/direct-cursus-computer-systems-trading-llc/yandex-weather/yandex-weather-rain-radar-26-12-31-release/yandex-weather-rain-radar-26-12-31-android-apk-download/) | 260120031 | `4arch_7dpi`, 79 072 064 байта |

Если Morphe сообщает `invalid code lengths set` при распаковке, скачайте файл с указанной страницы заново в обычном браузере и вручную укажите именно новую копию. При наличии настройки параллельной загрузки используйте одно соединение. APKMirror описывает ограничения многопоточной загрузки в [FAQ](https://www.apkmirror.com/faq/).

<details>
<summary>SHA‑256 для проверки скачанного файла</summary>

Почта `4arch_2dpi` — `0b77b20052380a87c755d89830562fdc0349cb4bc139f0a44908c2635106822b`

Погода `4arch_7dpi` — `921975fb68e8bf67470f7b3f266ae944cb24f4df49c006d55d8417737b2e45b0`

</details>

## Совместимые версии

| Приложение | Версия | Код версии | Файл | Патчи |
| --- | --- | --- | --- | --- |
| Яндекс Погода | 26.12.31 | 260120031 | APKM `4arch_7dpi` | 6 |
| Яндекс Почта | 9.36.0 | 129350 | APKM `4arch_2dpi` | 6 |
| Anixart | 11.2 | 26122510 | APK `anixart_v11-2.apk` | 2 |
| [Яндекс Музыка](https://www.apkmirror.com/apk/direct-cursus-computer-systems-trading-llc/yandex-music/yandex-music-books-podcasts-2026-12-2-177gpr-release/) | #177gpr и #172gpr | ниже | APKM и APKS | 19 |

Проверены применение патчей и содержимое выходных APK в двух режимах Morphe. На телефоне вход, синхронизация, уведомления, прогноз и воспроизведение не проверялись. Внешние плееры Anixart могут показывать собственную рекламу.

### Варианты Яндекс Музыки

| Яндекс Музыка | Код версии | Архив | Android | Архитектура и экран |
| --- | --- | --- | --- | --- |
| **2026.12.2 #177gpr** | 24026621 | APKM `1arch_2dpi` | 10+ | arm64-v8a, 480 или 640 dpi |
| **2026.12.2 #177gpr** | 24026621 | APKM `4arch_6dpi` | 12L+ | arm64-v8a, armeabi-v7a, x86, x86_64, 120–480 dpi |
| 2026.11.2 #172gpr | 24026571 | APKS | 7+ | Проверен архив #172gpr |

Оба варианта #177gpr имеют один код версии. Учитывайте требования конкретного архива. Music Cleanup проверяет имя пакета, версию и код сборки перед применением патчей. Версии #172.1gpr и #178gpr не поддерживаются.

В режиме поиска последней версии Manager не показывает список сборок и не сравнивает установленную версию с рекомендованной. Сайт и конкретный файл выбирает сервер Morphe. Для выбора вручную есть [каталог APKMirror](https://www.apkmirror.com/apk/direct-cursus-computer-systems-trading-llc/yandex-music/).

## Перед установкой

В Погоде и Почте при проблемах с определением региона или входом попробуйте сборку без **Limit network data**. После смены типа аккаунта потребуется повторный вход. Сохраните локальные данные перед удалением оригинала.

### Особенности Музыки

- Патч сетевой приватности ограничивает сбор сведений о VPN, SIM, Wi-Fi и DNS. Серверы по-прежнему видят IP соединения. При проблемах со входом, определением региона или подключением к колонке проверьте сборку без **Limit VPN and network data collection**.
- Патчи промоокон могут скрыть и полезные уведомления Плюса. Показ конкретных кампаний зависит от аккаунта.
- Предзагрузка Плюса по умолчанию выключена. Она расходует трафик и место в кэше даже без открытия меню. Баллы, категории и другие данные аккаунта по-прежнему загружаются с сервера.
- Если плеер подхватывает локальную очередь раньше, чем приходит состояние с другого устройства, отключите **Limit queue restore delay** при сборке.
- После паузы системная карточка плеера может исчезнуть. Чтобы сохранить возобновление из карточки, отключите **Disable media card restoration**.
- Проверены применение патчей, манифест и код APK в режимах FULL и STRIP_FAST. Подробности и ограничения собраны в [описании патчей](PATCHES.md).

## Проект

Исходники доступны по [GPLv3](LICENSE) с [дополнительным условием об именовании](NOTICE). В патчах аналитики использован код [Basil-AS/ru-apps-patches](https://github.com/Basil-AS/ru-apps-patches/tree/942c2ac926673db3c49c1a581ed3a9891e47023c).

Независимый проект, совместимый с Morphe. APK Яндекс Музыки в репозитории и релизах нет.
