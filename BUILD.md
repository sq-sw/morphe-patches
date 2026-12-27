# Сборка

Нужны JDK 21 с java и jar в PATH и PowerShell 7.4+. Скрипт зависимостей автоматически загружает и проверяет по SHA-256 [Morphe Desktop 2.1.1](https://github.com/MorpheApp/morphe-desktop/releases/tag/v2.1.1), [Kotlin 2.3.0](https://github.com/JetBrains/kotlin/releases/tag/v2.3.0) и [D8 8.13.17](https://storage.googleapis.com/r8-releases/raw/8.13.17/r8.jar). Для `-KotlinLibraries` укажите каталог `kotlinc/lib` или каталог с `kotlin-compiler-embeddable` и его зависимостями.

```powershell
pwsh -File scripts/dependencies.ps1
pwsh -File build.ps1
pwsh -File scripts/catalog.ps1
```

Скрипт кладёт JVM-классы и `classes.dex` в один `.mpp`. Manager читает DEX, а Morphe Desktop использует JVM-классы.

Вызов `targetMusic()` задаёт поиск последней версии и добавляет общую проверку сборки Музыки. Для остальных приложений это делает `AppBuild.feature()`. Manager объединяет версии всех патчей одного приложения. Для Яндекса используется поиск без номера версии, для Anixart указан APK 11.2. Каталог проверяет общую зависимость внутри каждого приложения, формат и подпись. В каждом наборе проверяются имя пакета, версия и код сборки.

## Проверка

Положите исходные архивы рядом с `verify.ps1`. Каждая команда создаёт отдельную папку в `.work` с неподписанными APK, логами и отчётами JSON.

```powershell
java -jar .work/morphe.jar list-patches --patches music-cleanup.mpp
pwsh -File verify.ps1
pwsh -File verify.ps1 -Mode STRIP_FAST
pwsh -File verify.ps1 -PlusPrefetch
pwsh -File verify.ps1 -Mode STRIP_FAST -PlusPrefetch -ShowCookieScreen -ShowFavoriteArtists
pwsh -File verify-apps.ps1
pwsh -File verify-apps.ps1 -Mode STRIP_FAST
```

Скрипт применяет стандартный набор с `--validate`, проверяет отчёт Morphe и читает ресурсы, манифест и выбранные инструкции DEX в готовых APK через `tests/VerifyMusic.java`. По умолчанию используется `FULL`. Флаг `-PlusPrefetch` добавляет необязательный патч предзагрузки Плюса. Флаг `-ShowCookieScreen` отключает скрытие окна cookie и проверяет исходную ветку запуска. Эти проверки не запускают приложение на Android.

Флаг `-ShowFavoriteArtists` сохраняет исходную проверку объявления о любимых артистах. Тест отдельно проверяет, что общий фильтр промоокон не блокирует это объявление и окно cookie. При добавлении новой сборки проверьте имена и состав классов AppMetrica и AppsFlyer.

`verify-apps.ps1` требует три оригинала из таблицы README с исходными именами файлов. Скрипт сверяет список применённых патчей для каждого пакета. `tests/VerifyApps.java` проверяет в собранных APK настройки Яндекс ID, обработчики push, конфигурации аналитики и изменения в коде рекламы. Он также ищет оставшиеся обращения к API скриншотов и сетевых данных.

## Выпуск версии

1. Обновите `VERSION` в формате `X.Y.Z`, добавьте в начало `CHANGELOG.md` раздел `## X.Y.Z` и обновите [описания патчей](PATCHES.md).
2. Выполните сборку и локальные проверки. В pull request GitHub Actions собирает MPP и сверяет имена патчей с документацией. Исходные APK в CI не требуются.
3. После слияния в `main` [GitHub Actions](.github/workflows/release.yml) публикует новый релиз с файлом `patches-X.Y.Z.mpp` и записывает `patches-bundle.json` и `patches-list.json` в репозиторий. Эти два файла обновляет бот. Изменения без повышения версии не создают релиз.

Для повторного запуска после сбоя используйте **Actions → Build and release → Run workflow** на ветке `main`.

### Если GitHub Actions недоступен

Выпустить версию можно из локального клона через [GitHub CLI](https://cli.github.com/). Потребуются авторизация `gh`, права на публикацию релизов и push в `main`. Убедитесь, что исходники новой версии уже отправлены в `main`, локальная ветка синхронизирована и параллельный выпуск в Actions не выполняется.

Из корня проекта выполните команды ниже. Последняя команда создаёт публичный релиз и отправляет метаданные в `main`. Уже опубликованная версия останется без изменений.

```powershell
$env:GITHUB_REPOSITORY = 'sq-sw/morphe-patches'
pwsh -File scripts/dependencies.ps1 &&
pwsh -File build.ps1 &&
pwsh -File scripts/catalog.ps1 &&
pwsh -File verify.ps1 &&
pwsh -File verify.ps1 -Mode STRIP_FAST &&
pwsh -File verify.ps1 -PlusPrefetch &&
pwsh -File verify.ps1 -Mode STRIP_FAST -PlusPrefetch -ShowCookieScreen -ShowFavoriteArtists &&
pwsh -File scripts/release.ps1
```
