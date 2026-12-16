# Перенос MouseMover → MMover

Дата: 30 сентября 2026. Цель: `C:\Users\antro\AndroidStudioProjects\MMover`, подтверждена пользователем. Эталон: фактическое рабочее дерево `C:\Users\antro\AndroidStudioProjects\MouseMover`, включая незакоммиченные и новые файлы, только для чтения.

## Итог

Применимые изменения из PORTING_GUIDE_RU.md реализованы. Основная матрица API 25, 28, 32, 36 пройдена. Дополнительные проверки и ограничения перечислены ниже. Изменения оставлены в рабочем дереве, без коммита, публикации и подписи production-сборки.

## Сопоставление перед реализацией и результат

| Область | Исходный MMover | Решение и результат |
| --- | --- | --- |
| Идентичность | com.divinegames.mmover, 104 / 1.04, RuStore | Сохранены пакет, версия, бренд, контакты, иконки, настройки подписи и карточка магазина |
| Стек | min 24, compile/target 35; Kotlin 2.0.21, AGP 8.12.3, Gradle 8.13 | Сохранён; добавлены необходимые AndroidX/coroutines и desugaring для java.time на старых API |
| Движение | Логика внутри Activity, старые фоны | MotionController, scheduler, монотонные deadlines, один callback, остановка при onPause, освобождение при destroy/detach |
| Фоны | Растровые фоны и старые значения preferences | Пять процедурных фонов, 240×240 BitmapShader, отменяемая генерация вне UI, preview; безопасная миграция старых ID |
| Направление | Старое движение | Поворот через 2000 px пути; полосы вверх/вниз, остальные случайно; Choreographer при animator scale 0/1 |
| Defaults | Старые значения 5 с / 300 пикс/с | 10 с / 500 пикс/с только при отсутствующих ключах; сохранённые значения не перезаписываются; pause_duration остаётся шагами по 5 с |
| UI и навигация | Старые Main, Settings, Start, Info | Новые панели, шапка/insets, подсказки, настройки с preview, инструкция/FAQ, правильное восстановление и возврат к существующему Main |
| Waiting | Затемнение, таймер | Сохранены чёрный фон, центральный таймер, режим и остановка по нажатию |
| Доступ за награду | Логика внутри Activity | RewardAccess/Session/Controller, сохранение даты/флага, полночь, защита от повторной выдачи; только callback награды |
| Реклама | Только Yandex Mobile Ads 7.17.0 | Собственный Yandex-only MainAdsController; lifecycle, защита поздних callbacks/дублей, корректное закрытие, ошибки/retry, sticky refresh оставлен SDK |
| Firebase / AdMob / UMP / медиация | Нет действующей интеграции | Не добавлены; региональные политики и privacy-flow эталона неприменимы |
| Оплата | Информационный диалог, действующего биллинга нет | Сохранено; перенос не внедряет покупку или Google Play Billing |
| Локализации | EN/RU/DE/FR | Сохранены исходные тексты, добавлены необходимые новые строки и массивы; проверены четыре языка |
| R8 / backup | Shrinking в release | Сборка release проходит, сохранены SourceFile/LineNumberTable; banner_timing исключён из cloud/device transfer backup |
| Документация | Руководство, нет собственных актуальных правил | Создан AGENTS.md для MMover, настоящий отчёт; исходное руководство сохранено |

Ссылки «Поделиться»/«Оценить» направлены на исходную карточку RuStore. HEAD-запрос подтвердил HTTP 200 с перенаправлением на `https://www.rustore.ru/catalog/app/com.divinegames.mmover`. Обработка отсутствующего обработчика Intent предусмотрена. Google Play ссылки эталона не перенесены.

Release ID сохранены: верхний `demo-banner-yandex` (так было в MMover), нижний `R-M-17944676-2`, rewarded `R-M-17944676-3`. Debug использует только demo ID. Исходная сетевая политика с разрешённым cleartext сохранена; HTTPS-only не заявляется. largeHeap, manifest и собственные permissions не изменены.

## Сборки и статические проверки

- Исходные assembleDebug, testDebugUnitTest и lintDebug прошли до переноса; исходный APK сохранён для проверки обновления.
- После переноса: assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug, assembleRelease — успешно. Release с R8/resource shrinking, unsigned.
- JVM: **54 теста, 0 failures/errors** (Motion, MovementDirection, ProceduralBackground, RewardAccess, AdRequestPolicy, BannerRefreshController, DiagnosticThrottle, исходный example).
- Lint: **0 ошибок, 109 предупреждений**, исходно 0/94. Предупреждения включают legacy-ресурсы, рекомендации обновления/KTX/layout; общих suppress не добавлено. Исходный дефект нулевой ширины скрытого spinner из эталона не перенесён.
- В releaseRuntimeClasspath нет Firebase, AdMob, UMP и Google Play Billing; Yandex остался 7.17.0. Транзитивная аналитика AppMetrica не является интеграцией оплаты приложения.
- `git diff --check` — успешно. Аудит хэшей: 171 файл исходников/ресурсов эталона без изменений, 39 защищённых файлов MMover без изменений. Пользовательская правка `.idea/deviceManager.xml` сохранена.

Логи: `artifacts/porting/final-build.log`, `release-dependencies.txt`, `preservation-audit.json`, исходные APK/хэши/lint рядом. Детали тестов: `app/build/test-results/testDebugUnitTest`, lint: `app/build/reports/lint-results-debug.html`.

## Основная матрица Android

| API / AVD | Основная регрессия | animator scale 0 | Обновление / чистая установка | Итог |
| --- | --- | --- | --- | --- |
| 25 / Small_Phone | 35/35 | 10/10 | 1/1 + 1/1 | 47/47 |
| 28 / Pixel_3 | 35/35 | 10/10 | 1/1 + 1/1 | 47/47 |
| 32 / Pixel_6_Pro | 35/35 | 10/10 | 1/1 + 1/1 | 47/47, окончательный повтор api32-retry |
| 36 / Medium_Phone_API_36 | 35/35 | 10/10 | 1/1 + 1/1 | 47/47 |

Основной набор: MainFlow, SettingsNavigation, SettingsLayout, BackgroundPreview, ProceduralBackground, MovementDirection, Onboarding, HelpScreens, ButtonHints, SplashLifecycle, RewardedDialog. animator scale 0: MainFlow + MovementDirection. Это повторные запуски части тех же методов, не 47 различных методов на каждом API.

Обновление проверено установкой нового debug APK поверх сохранённого baseline debug APK с тем же пакетом/отладочной подписью. Сохранены заданные старые значения active=7, speed=700, pause=17, brightness=65, vibration=false, язык RU, маркер даты/доступа; старый фон мигрировал в mosaic. Отдельно после очистки данных временного AVD проверены defaults 10/500/noise. Production-обновление с релизной подписью не проверялось.

AVD запускались последовательно с `-read-only -no-snapshot`, изменения настроек оставались в одноразовых сеансах. Пользовательские устройства не очищались. Логи и скриншоты: `artifacts/porting/api25`, `api28`, `api32-retry`, `api36`.

## Дополнительные проверки

- API 31 Pixel 6: геометрия шапки и четыре сценария rewarded-диалога — **5/5**.
- API 36, тёмная тема и шрифт 1.5: FAQ/инструкция, layout настроек, preview — **9/9**.
- API 36, live demo Yandex: загрузка двух баннеров и rewarded, сохранение контроллера/баннеров после посещения инструкции — **1/1**. Второй opt-in метод в этом запуске пропущен; строка JUnit OK(2 tests) не означает два исполненных сетевых теста.
- API 36 с отключёнными Google Play services и Play Store: **20/20** (1 проверка SDK/движения + 19 основного сценария). Отключение обоих точных имён пакетов подтверждено; файлы environment.txt, optional-sdk.txt, core.txt в api36-no-gms-verified.
- API 25 Nexus 9: свежий повтор **9/9**, затем шрифт 1.5 **9/9** (SettingsLayout, BackgroundPreview, HelpScreens). Скриншоты и логи api25-tablet-retry. Команда переключения системной ночной темы на этом API не поддерживается; второй файл назван tablet-dark-large-font.txt, но он подтверждает крупный шрифт, не тёмную тему. Тёмная тема проверена отдельно на API 36.
- Demo rewarded: загрузка, реальный просмотр и выдача награды/даты подтверждены. Полный сетевой тест возврата **не прошёл**: Main остался STARTED после ожидания закрытия экрана SDK. У demo-кнопки нет accessibility-подписи; Back и попытка визуального закрытия в срок не завершили сценарий. Файлы api25-sdk/rewarded-playback.txt, api25-reward-retry, api25-reward-final; последний содержит скриншот. Возврат после реального demo-показа требует ручной проверки на устройстве; успешным этот тест не считается.

## Память API 25

Фактические RAM 1 055 096 832 байт, heap limit 256 МиБ; `wm size 1200×1800`, область приложения 1200×1704. Все пять фонов, прогрев, два цикла движения, 100 переключений, одинаковый явный GC до/после.

| Режим | PSS до → после GC, КиБ | Java до → после, КиБ | Native до → после, КиБ |
| --- | --- | --- | --- |
| Рекламные запросы заблокированы | 37 671 → 36 360 | 6 936 → 5 518 | 16 822 → 16 702 |
| Demo SDK: оба баннера и rewarded загружены | 59 690 → 60 062 | 36 954 → 35 463 | 23 275 → 23 308 |

Оба прогона прошли, OOM нет. SDK diagnostics подтверждает загрузку всех трёх блоков во втором прогоне. 230 400 байт — размер только пикселей одной текстуры, не память приложения. PSS отражает короткие локальные замеры; они не доказывают отсутствия долгосрочных утечек. Raw CSV/device/meminfo: `api25/background-memory` и `api25-sdk/screens-and-metrics/background-memory-sdk`.

## Обнаруженные проблемы проверки

- API 28: первый AVD не подключился к ADB; свежий запуск прошёл.
- API 32: первый основной прогон 33/35 и animator0 9/10. Исправлен тестовый harness: ожидание результата UI-клика и вызов ActivityScenario.onActivity на главном потоке через onFrameActivity, без off-thread ожидания idle при непрерывном Choreographer. Условия проверок сохранены, production-код из-за этого не менялся. Окончательный повтор полностью успешен; ранние логи сохранены.
- Первоначальная попытка отключения GMS на API 36 отключила лишь Play Store: проверка по подстроке ошибочно совпала с gms.supervision. Этот прогон не считается проверкой отсутствующих GMS. Повтор проверяет точное имя основного пакета через pm list packages -d.
- Первый планшетный AVD потерял системный процесс ActivityManager при прогоне локализаций; instrumentation сообщил System has crashed. Этот первый запуск не считается успешной проверкой; повтор в свежем AVD прошёл полностью.
- Первый сетевой rewarded-тест получил награду, но Back не закрыл экран SDK. Повторы с поиском доступной кнопки и визуальным закрытием также не подтвердили возврат в RESUMED. Проверки выдачи награды и даты прошли до этого assertion. Production-код не менялся; незавершённый сетевой сценарий оставлен явным ограничением.

## Ограничения и дальнейшая приёмка

Полный сетевой сценарий закрытия demo rewarded и возврата требует ручной проверки (описанный выше opt-in тест не прошёл). Не проверены физическая мышь, рабочий производственный rewarded-блок, подписанный release и обновление поверх магазинной версии. Сборка unsigned release не заменяет эти проверки. Подпись/публикация не выполнялись согласно руководству. Чистого AOSP-образа без GMS нет; отключение пакетов в Google API AVD не эквивалентно проверке на таком образе. Полноценная оплата остаётся отдельной задачей, поскольку исходный MMover её не реализовывал.

Поведение SDK refresh сверено с [официальным FAQ Yandex](https://ads.yandex.com/helpcenter/en/support/faq/sdk-integration). Причина harness-ожидания сверена с [исходником ActivityScenario](https://github.com/android/android-test/blob/main/core/java/androidx/test/core/app/ActivityScenario.java).

## Дополнение 2026-10-24: core-fixes archive

Перенос применимых исправлений завершён. Цель — MMover 2.01/201, ветка 201. До начала изменений рабочее дерево было чистым. Проверены SHA256 всех 13 записей пакета MouseMover-core-fixes-for-second-app.zip; эталон MouseMover использовался только для чтения. Версия и настройки сборки берутся из текущего проекта, а не из устаревших сведений сентябрьского отчёта выше.

### Сопоставление и изменения

- A: Main имел только tint стандартного SwitchCompat. Добавлены собственные XML thumb/track и их назначение в activity_main.xml до создания View. Переключатель больше не зависит от растровых ресурсов AppCompat, вынесенных в density split.
- B: vibration_enabled использовал стандартный widget SwitchPreferenceCompat. Добавлен settings_switch_widget с теми же XML shapes, обязательным switchWidget ID и отключёнными clickable/focusable; обработка клика остаётся у строки preference.
- Существующие цвета совпали с эталоном и сохранены. Ключи/defaults, ограничения доступа за награду, package/namespace, версия, реклама, платежи, подпись, зависимости и manifest не изменялись. Production Kotlin-код не менялся.
- Адаптирован StealthSwitchResourcesTest; добавлен CoreUiRegressionTest для клика строки, сохранения и accessibility-прокрутки. В MainFlowTest добавлен scrollTo перед кликом «Не сейчас»: при шрифте 150% на API 25 кнопка лежит в штатной прокручиваемой панели Material-диалога. Условия проверки награды и production-диалог не изменены.

C1: собственные Toast проходят BaseActivity.showSafeToast с lifecycle guard, который не перехватывает асинхронный Toast$TN. Источник события эталона неизвестен; исправление Toast BadToken не заявляется. C2: accessibility не отключалась, реальное действие прокрутки проверено. C3–C5 (Meizu ANR, broadcast, native thread OOM) не имеют установленного источника в MMover, поэтому изменения framework/manifest/потоков не внесены. Исключённые рекламные исправления не переносились.

### Проверки текущих исправлений

Сборки assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug, assembleRelease и bundleRelease успешны. Release собран с R8/resource shrinking. JVM: **54/54**, без failures/errors. Lint до и после: **0 ошибок, 108 предупреждений**, набор предупреждений не изменился. Финальная сборка androidTest и lint также успешны после удаления экспериментального release-only теста.

| API / AVD | Шрифт 100% | Шрифт 150% | Логи |
| --- | --- | --- | --- |
| 25 / Small_Phone | 7/7 | 7/7 | api25-retry |
| 28 / Pixel_3 | 7/7 | 7/7 | api28 |
| 32 / Pixel_6_Pro | 7/7 | 7/7 | api32 |
| 36 / Medium_Phone_API_36 | 7/7 | 7/7 | api36 |

Итого **56 успешных запусков методов**, а не 56 уникальных тестов. В каждом запуске два resource-теста проверяют реальные Main layout и PreferenceGroupAdapter в светлой/тёмной теме при density 160/240/320/560/640. Дополнительно проверены: изменение вибрации ровно один раз на клик строки, сохранение после пересоздания и повторного открытия, правила доступа главного переключателя, ширина настроек и реальное accessibility ACTION_SCROLL_FORWARD в инструкции. TalkBack вручную не проверялся. Первый API 25 дал 6/7 при крупном шрифте из-за прокрутки тестом; окончательный повтор после исправления harness прошёл полностью.

Minified release отдельно проверен на API 32 обычным запуском через launcher с установкой **только base-master.apk**, без density split. В данном AAB нет отдельного ABI split. Main и Settings открылись; строка вибрации переключила true → false, значение сохранилось после остановки процесса и нового запуска. Скриншоты просмотрены, AndroidRuntime не содержит fatal-ошибок. Диагностические APK из unsigned AAB подписаны только стандартным debug-ключом; production-ключи не использовались. Сеть временного release-эмулятора отключена. Готовность к загрузке в магазин с production-подписью этой проверкой не заявляется.

Две промежуточные проблемы диагностики сохранены в логах: первая установка ошибочно ожидала отсутствующий ABI split; затем debug AndroidJUnitRunner не стартовал поверх minified release из-за отсутствующего kotlin.jvm.internal.Intrinsics. Это ошибки тестового инструмента, не успешные тесты приложения. Несовместимый экспериментальный ReleaseSwitchSmokeTest удалён из исходников; release проверен через интерфейс, без ослабления R8/production-конфигурации.

Все AVD запускались последовательно в одноразовых сеансах -read-only -no-snapshot и закрыты. git diff --check прошёл. Аудит 214 исходных tracked-файлов подтвердил только пять ожидаемых изменений; остальные 209, включая конфигурацию и production Kotlin, совпали по SHA256. Добавлены три ресурса и два тестовых файла. Коммит, push и публикация не выполнялись.

Логи, исходный пакет и аудит: artifacts/core-fixes-2026-10-24/ (исключены из Git). Основные файлы: build.log, final-validation.log, preservation-audit.json, baseline-lint.xml; каталоги матрицы указаны в таблице. Финальная release-проверка: api32-release-ui/result.txt, runtime-log.txt, XML и скриншоты. Неуспешные попытки: api25, api32-release. Результаты unit/lint также находятся в app/build/test-results/testDebugUnitTest и app/build/reports/lint-results-debug.html. AAB: app/build/outputs/bundle/release/app-release.aab, без production-подписи.

## Обновление 2026-10-24: target SDK 37 / Yandex 8.6.0

Обновление завершено. В app/build.gradle.kts установлены compileSdk=37 и targetSdk=37. minSdk=24, package/namespace com.divinegames.mmover, versionName=2.01 / versionCode=201 и настройки подписи сохранены. Использована установленная финальная платформа Android 37.0 revision 2 (PreviewSdkInt=0). Версии AGP/Gradle/Kotlin не менялись; AGENTS.md приведён в соответствие фактической конфигурации.

Yandex Mobile Ads обновлён с 7.17.0 до **8.6.0**. На момент проверки это latest/release в Maven Central, версия также подтверждена [официальной историей изменений](https://ads.yandex.com/helpcenter/en/dev/android/changelog-android). Выполнена необходимая [миграция API 8](https://ads.yandex.com/helpcenter/en/dev/android/release/8-0-0-migration):

- MobileAds заменён на YandexAds.
- Баннеры используют AdRequest.Builder(adUnitId) и BannerAdSize.sticky; удалены устаревшие callbacks ухода/возврата.
- Rewarded использует AdRequest и listener, переданный непосредственно в loadAd; при закрытии контроллера вызывается cancelLoading.
- Сохранены lifecycle/generation guards, защита от повторной загрузки и выдачи награды, refresh-политика, пользовательские настройки и все рекламные ID. SDK используется только Yandex; AdMob/Firebase/UMP/Google Play Billing не добавлены. Транзитивная AppMetrica обновилась вместе с SDK до 8.5.1; её analytics-billing-модули не являются интеграцией платежей приложения.

### Сборки и аудит

Успешны assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug, assembleRelease и bundleRelease. Release использует R8/resource shrinking. JVM: **54/54**, failures/errors=0. Lint: **0 ошибок / 105 предупреждений**, было 0/108; удалились только предупреждения об устаревших target SDK, compile SDK и Yandex SDK. Новых lint-предупреждений нет.

Готовый release APK проверен aapt2: targetSdk=37, minSdk=24, версия 2.01(201). Список permissions совпадает с предыдущей сборкой; native-библиотек в APK нет. Рекламные ID и условия выбора debug/demo проверены сравнением с сохранённым MainAdsController. git diff --check прошёл. Из 214 исходных tracked-файлов изменены только девять ожидаемых файлов суммарно для обновления SDK и предыдущего переноса; неожиданных изменений нет.

### Runtime-проверки с targetSdk=37

| API / AVD | Регрессия | Дополнительно |
| --- | --- | --- |
| 25 / Small_Phone | 29/29 | 2/2 live demo |
| 28 / Pixel_3 | 29/29 | — |
| 32 / Pixel_6_Pro | 29/29 | — |
| 36 / Medium_Phone_API_36 | 29/29 | 10/10 при шрифте 150%; 2/2 live demo |

Итого **130 успешных запусков методов** на эмуляторах. Регрессия: MainFlowTest, RewardedDialogTest, SettingsNavigationTest, HelpScreensTest, CoreUiRegressionTest, StealthSwitchResourcesTest, SettingsLayoutTest. Проверены движение/остановка/фон, навигация и пересоздание, системные отступы, четыре локализации, сохранение настроек, обе темы и XML-переключатели на пяти плотностях, правила rewarded-доступа.

Live demo на API 25 и 36: реально загрузились оба баннера и rewarded, возврат из инструкции сохраняет контроллер и загруженную рекламу; инициализация SDK не блокирует движение. Оба opt-in параметра включены, каждый из двух методов исполнялся, пропусков не было. Логи подтверждают интеграцию/инициализацию Yandex Mobile Ads 8.6.0. Производственные объявления не нажимались; тесты использовали только debug/demo ID. Полный просмотр/закрытие rewarded в рамках этого обновления не запускался; успешная загрузка не выдаётся за проверку playback.

Все AVD запускались последовательно в одноразовых сеансах -read-only -no-snapshot и закрыты. Пользовательские AVD и их сохранённые данные не изменялись.

### Ограничение проверки API 37 на первом этапе — устранено ниже

На момент завершения первого этапа сборка с API 37 была подтверждена, но runtime API 37 оставался непроверенным: отсутствовал системный образ и требовалось обновление эмулятора. Настройка compile/target сверена с [Android Developers](https://developer.android.com/about/versions/17/setup-sdk). По последующему запросу пользователя среда обновлена и runtime-тесты выполнены; окончательные результаты приведены в разделе «Дополнительная проверка API 37» ниже.

Логи и аудит: artifacts/core-fixes-2026-10-24/sdk37-yandex86/. Основные файлы: final-build.log, release-dependencies.txt, artifact-audit.json, preservation-audit.json, build-artifact-hashes.json; результаты runtime — api25/api28/api32/api36. В sdk37-validation.ps1 сохранены команды матрицы.

AAB: app/build/outputs/bundle/release/app-release.aab. Release APK: app/build/outputs/apk/release/app-release-unsigned.apk. Production-подпись, коммит, push и публикация не выполнялись. Исправления переключателей из предыдущего архива сохранены.

## Дополнительная проверка API 37 — 2026-10-24

По запросу пользователя Android Emulator обновлён с 37.1.11 до **37.2.12** (build 16428233); установлены официальные Android SDK Command-line Tools 23.0 и Google APIs x86_64 system image API 37.0. Создан отдельный AVD **MMover_API_37** на основе Pixel 6 (RAM 2048 МБ). Образ и устройство сохранены для дальнейшего запуска через Device Manager Android Studio. Существующие AVD не менялись.

На реально загруженном устройстве подтверждены Android **17**, SDK **37**, sdk_full=37.0, codename=REL. Установленный MMover имеет versionCode=201, minSdk=24, targetSdk=37. Предыдущее ограничение проверки API 37 снято.

### Совместимость тестовых библиотек

Первый прогон дал 20/29: девять тестов с UI-вводом завершились NoSuchMethodException InputManager.getInstance внутри Espresso 3.6.1. Это несовместимость тестового инструмента с Android 17. Обновлены только зависимости androidTest: **Espresso 3.7.0**, **AndroidX JUnit 1.3.0**. Переход с reflection на getSystemService описан в [официальных AndroidX Test release notes](https://developer.android.com/jetpack/androidx/releases/test). Условия тестов и код приложения для этого не менялись. Ранние логи сохранены в api37-initial.

### Окончательные результаты

| Конфигурация API 37 | Результат | Лог |
| --- | --- | --- |
| Телефон, основной набор | 29/29 | api37/regression.txt |
| Телефон, шрифт 150% | 10/10 | api37/large-font.txt |
| Телефон, live demo Yandex 8.6.0 | 2/2 | api37/demo-loading.txt |
| Широкий экран 2560×1600, density 320 (1280×800 dp) | 12/12 | api37-tablet/regression.txt |

Итого **53 успешных запуска методов**, без пропусков в этих наборах. Проверены движение/остановка, настройки и пересоздание, системные отступы, темы, XML-переключатели, крупный шрифт, справка и EN/RU/DE/FR. На широком экране дополнительно проверены шапка, навигация/смена языка, справка и ширина настроек. Это отдельный одноразовый сеанс того же AVD с временным изменением размера/плотности; постоянный профиль Pixel 6 сохранён. Скриншоты Main, Settings и инструкции просмотрены для телефона и широкого экрана.

В live demo реально загрузились оба баннера и rewarded; возврат из инструкции сохраняет контроллер и баннеры, SDK не блокирует движение. Оба opt-in параметра liveYandex/optionalSdk включены. Полный просмотр/закрытие rewarded здесь не запускался. Использовались только debug/demo ID.

Сборки assembleDebug, assembleDebugAndroidTest, assembleRelease и bundleRelease успешны; JVM **54/54**. Финальный lint с принудительным повтором задач: **0 ошибок / 103 предупреждения**. Первичная попытка lint использовала устаревшие данные quickfix из кэша; после :app:lintDebug --rerun-tasks проверка завершилась успешно. SHA256 debug APK, unsigned release APK и AAB совпадают с предыдущей сборкой SDK 37 / Yandex 8.6.0: изменение тестовых зависимостей не изменило приложение.

В финальных logcat телефона и широкого экрана нет FATAL EXCEPTION, ANR приложения или Fatal signal. Все тестовые сеансы -read-only -no-snapshot закрыты. Установленные SDK/образ и новый AVD сохранены; временные копии установщика удалены. git diff --check прошёл. Идентификаторы, подпись, рекламные и платёжные настройки не менялись; коммит, push и публикация не выполнялись.

Логи и воспроизводимые команды: **artifacts/core-fixes-2026-10-24/api37-validation/**. Итог: summary.json; окружение: runtime-version.json, installed-app.txt, emulator-after.properties, system-image-package.xml; контрольные суммы: artifact-hashes.json. Сборки: test-tools-build.log, fresh-lint.log; сценарии: run-api37.ps1 и run-api37-tablet.ps1; скриншоты: api37/screens и api37-tablet/screens. Логи установки: sdk-install.log и image-install.log. Неуспешный первый прогон оставлен в api37-initial и не включён в итоговые 53 успешных запуска.

## Обновление зависимостей и Gradle DSL — 2026-10-24

Обработан список из 22 предупреждений пользователя. Версии сверены с метаданными официальных Google Maven / Maven Central; использованы стабильные релизы, без alpha/beta. AGP 9.4.1, Gradle 9.6.0, compile/target SDK 37 и minSdk 24 сохранены.

### Ответ по каждому пункту

| № | Предупреждение | Выполнено |
| --- | --- | --- |
| 1 | activity-ktx 1.9.0 → 1.13.0 | Удалена неиспользуемая запись и версия activityKtx. Приложение использует activity 1.13.0. |
| 2 | core-splashscreen 1.0.1 | Обновлён до 1.2.0. |
| 3 | org.jetbrains.kotlin.android 2.2.10 | Kotlin обновлён до 2.4.21. Отдельный Android Kotlin plugin удалён; используется встроенная поддержка AGP с kotlin-gradle-plugin 2.4.21 в корневом buildscript classpath. Фактический compiler-embeddable 2.4.21 подтверждён dependencyInsight. |
| 4 | core-ktx 1.16.0 | Обновлён до 1.19.1. |
| 5 | appcompat 1.7.1 | Обновлён до 1.8.0. |
| 6 | lifecycle-viewmodel-ktx 2.8.1 | Обновлён до 2.11.0. |
| 7 | lifecycle-runtime-ktx 2.8.1 | Обновлён до 2.11.0; общая версия Lifecycle сохранена. |
| 8 | Material 1.12.0 | Обновлён до 1.14.0. |
| 9 | activity 1.10.1 | Обновлён до 1.13.0. |
| 10 | constraintlayout 2.2.1 | Обновлён до 2.2.2. |
| 11 | Google play-services-ads 23.0.0 | Удалена неиспользуемая запись и версия; Google Ads не добавлен в приложение. |
| 12 | Appodeal sdk 3.7.0.0 | Удалена неиспользуемая запись и версия; Appodeal не добавлен в приложение. |
| 13 | recyclerview 1.3.2 | Обновлён до 1.4.0. |
| 14 | coroutines-android 1.9.0 | Обновлён до 1.11.0. |
| 15 | Неиспользуемый alias androidx-activity-ktx | Удалён вместе с пунктом 1. |
| 16 | Неиспользуемый alias play-services-ads | Удалён вместе с пунктом 11. |
| 17 | Неиспользуемый alias sdk | Удалён вместе с пунктом 12. |
| 18 | Устаревший android / BaseAppModuleExtension | Удалён android.newDsl=false; сборка действительно использует публичный ApplicationExtension. Также удалён android.builtInKotlin=false. |
| 19 | Устаревший kotlinOptions | Перенесён в kotlin.compilerOptions вне android. |
| 20 | Устаревший строковый jvmTarget | Использован типизированный JvmTarget.JVM_11; Java/Kotlin bytecode target остался 11. |
| 21 | enableSplit помечен Incubating | Публичный BundleLanguage.enableSplit в AGP 9.4.1 всё ещё имеет эту аннотацию. Настройка сохранена для доступности всех языков; добавлены объяснение и локальный //noinspection UnstableApiUsage только перед присваиванием. Это документированное подавление IDE-инспекции, а не снятие аннотации в AGP. |
| 22 | activity_main.xml: modeSwitch с weight=1 и wrap_content | layout_width заменён на 0dp. XML thumb/track, цвета и правила доступа сохранены. |

Основания миграции: [встроенная поддержка Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin), [обновление KGP в AGP](https://developer.android.com/build/releases/agp-9-0-0-release-notes#runtime-dependency-on-kotlin-gradle-plugin-upgrade), [compilerOptions](https://kotlinlang.org/docs/gradle-compiler-options.html), [BundleLanguage](https://developer.android.com/reference/tools/gradle-api/9.4/com/android/build/api/dsl/BundleLanguage), [точечное подавление UnstableApiUsage](https://www.jetbrains.com/help/inspectopedia/UnstableApiUsage.html). Аннотация Incubating дополнительно проверена javap в установленном gradle-api-9.4.1.jar.

### Сборки и сохранение настроек

Успешны assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug, assembleRelease и bundleRelease; release использует R8/resource shrinking. JVM: **54/54**, без failures/errors. Lint: **0 ошибок / 88 предупреждений**, было 0/103; удалились 14 предупреждений об обновлении зависимостей и InefficientWeight. Новых предупреждений нет. В libs.versions.toml, app/build.gradle.kts и activity_main.xml предупреждений Android Lint нет. Остальные 88 относятся к ранее существовавшим замечаниям вне присланного списка. IDE-инспекция отдельно в Android Studio не запускалась; после изменений требуется Gradle Sync для актуализации её модели.

Проверены фактические ApplicationExtension, JVM_11, minSdk/targetSdk и все прямые версии releaseRuntimeClasspath. В готовом AAB сохранён LANGUAGE negate=true (языковых split нет). Пакет com.divinegames.mmover, версия 2.01/201, production-код Kotlin, рекламные ID/политики, подпись и платёжные настройки не менялись. Yandex Mobile Ads остался 8.6.0; Google Ads и Appodeal отсутствуют в runtime-графе. Удалены только два флага старого Kotlin/DSL; остальные ранее заданные параметры AGP/R8 сохранены.

### Runtime-проверки

| API / конфигурация | Основной набор | Дополнительно |
| --- | --- | --- |
| 25 / Small_Phone | 29/29 | Шрифт 150% 10/10; live demo 2/2 |
| 28 / Pixel_3 | 29/29 | — |
| 32 / Pixel_6_Pro, окончательный повтор | 29/29 | Временный авиарежим в read-only сеансе |
| 36 / Medium_Phone_API_36 | 29/29 | — |
| 37 / MMover_API_37 | 29/29 | Шрифт 150% 10/10; live demo 2/2 |
| 37 / широкий экран 2560×1600, density 320 | 12/12 | SplashLifecycleTest 3/3 |

Итого **184 успешных запуска методов в окончательных наборах**, без пропусков. Скриншоты главной панели просмотрены на маленьком/обычном/широком экране, а также Settings на широком экране. Сохранились обе темы, четыре локализации, переключатели, движение/остановка, настройки и поведение при пересоздании. Live demo проверяет реальную загрузку двух баннеров и rewarded и сохранение баннеров после инструкции; полный просмотр/закрытие rewarded в эту проверку не входил. SplashLifecycleTest проверяет задержку заставки, уход в фон, возврат и уничтожение.

Первый API 32 дал 28/29. Системный лог показывает запуск com.android.settings/.sim.SimDialogActivity в 18:19:45, затем onPause/onResume MainActivity во время ожидания теста. Приложение остановилось при уходе в фон, после чего тест не увидел ожидаемое состояние. Полный повтор в свежем read-only сеансе с временным авиарежимом дал 29/29 без изменений APK, тестов и assertions. В повторе система также инициировала SIM-диалог, но уже на другой фазе; отсутствие этого системного диалога не заявляется. Первый прогон сохранён в api32/ и не включён в 184 успешных запуска; окончательный — api32-retry/. Ключевые строки диагностики: api32-sim-dialog-diagnosis.txt.

В финальных logcat нет FATAL EXCEPTION, ANR приложения или Fatal signal. Эмуляторы запускались последовательно с -read-only -no-snapshot и закрыты. Данные пользовательских устройств не очищались. git diff --check прошёл; аудит исходных tracked-файлов показывает только семь ожидаемых изменений этой задачи (каталог, два build.gradle.kts, gradle.properties, activity_main.xml, AGENTS.md и этот отчёт). Production Kotlin и androidTest-код не менялись.

Артефакты: artifacts/core-fixes-2026-10-24/dependency-cleanup/ (исключены из Git). Сохранены исходные семь файлов before/, source-hashes-before.json, stable-versions.json и XML метаданных; build.log, kotlin-compiler.log, resolved-dependencies.log, dsl-verification.log, bundle-config.json, release-badging.txt, final-lint.xml, lint-delta.json, unit-summary.json. Итоги: test-summary.json, source-change-audit.json и build-artifact-hashes.json. Сценарии: run-matrix.ps1, run-api32-retry.ps1 и run-tablet.ps1. Коммит, push и публикация не выполнялись.

## Нативная оценка RuStore — 25.10.2026 (завершено)

Проверены старый диалог, lifecycle MainActivity, реклама и официальная документация SDK Review 10.5.2. План: независимая проверяемая политика сеансов/лимитов, нативный SDK без предварительного вопроса, сохранение never_show_rating, пункт страницы RuStore; затем JVM, lint, debug/release и Android-матрица API 25/28/32/36/37. Исходные файлы и хеши сохранены в artifacts/core-fixes-2026-10-24/rustore-review-2026-10-25/.


Реализованы ReviewPolicy/ReviewController/PreferenceReviewStore и RuStoreReviewGateway; SDK 10.5.2, minSdk библиотеки 23. Порог: три ручных завершения от 2 минут, суммарно 10 минут, два разных календарных дня. Время циклического ожидания входит в сеанс. Уход в фон прерывает сеанс без зачёта. После Стоп задержка 1 секунда; новые действия, потеря фокуса и lifecycle отменяют подготовку. Повторы: 14 дней после первого, 60 дней после следующих, каждый раз 3 новых сеанса; максимум 3 запуска формы за скользящие 365 дней. Ошибки подготовки дают паузу 24 часа, таймаут подготовки 15 секунд; после полноэкранной рекламы пауза 2 минуты. Старый never_show_rating сохраняется, ReviewExists прекращает напоминания, успешное завершение формы не считается доказательством оценки. Пункт страницы RuStore переведён на EN/RU/DE/FR; старый диалог и его строки удалены.

Первичная сборка debug/release APK и AAB успешна; JVM 81/81 (27 новых), lint без ошибок. Идёт Android-матрица. После устранения нового UseKtx выполняется окончательная сборка; API 37 будет повторён на окончательном APK, первоначальные результаты сохранятся отдельно.


Runtime-прогресс: API 37 окончательный APK — 40/40 основной набор, 21/21 шрифт 150%, 2/2 live demo. API 25 — 40/40 и 21/21; отдельный live demo дал 1/2, SDK загрузился, но запросы объявлений вернули network error (код 3). Запланирован повтор только сетевой проверки в свежем AVD; основной прогон продолжен на API 28/32/36. Первый API 37 (38/40) сохранён: UI-тесты обращались к окнам до окончания enter transition; исправлено явным выбором root окна и ограниченным ожиданием видимости без ослабления assertions. Первый сеанс API 25 был остановлен перед тестами при замене harness.


API 28: окончательный основной набор 40/40. Завершён аудит исходников: изменены только ожидаемые файлы оценки, подключения SDK и документация; исходные незакоммиченные файлы переноса не изменены. Итоговый lint 0 ошибок / 84 прежних предупреждения (было 88), новых нет. Release-граф подтверждает Yandex Mobile Ads 8.6.0 и RuStore Review 10.5.2 с его штатными core/analytics/activitylauncher/metrics/reactive; Billing/Google Review не добавлены.


API 32 первый окончательный прогон: 39/40, все 11 новых review-тестов успешны. Существующий SettingsLayoutTest не довёл жестом pause_duration до минимума (ожидалось 0, фактически 159). Продукционный код настроек и этот тест не менялись. Запланирован полный повтор в свежем AVD с теми же APK и assertions; причинная связь с интеграцией оценки не установлена. Логи первого прогона сохранены в api32-final/.


API 36: 40/40, включая реальный RuStoreReviewGateway при отсутствии клиента RuStore. Все 11 новых Android-тестов оценки прошли на API 25, 28, 32, 36 и 37. Основная матрица завершена; выполняются отдельные повторы API 32 и сети API 25. Production APK между окончательными прогонами не изменялся.

### Итог проверки нативной оценки

| API / AVD | Основной набор | Дополнительные проверки |
| --- | --- | --- |
| 25 / Small_Phone | 40/40 | Шрифт 150% 21/21; demo-реклама 1/2, повтор также 1/2 (network error, код 3); меню на двух размерах шрифта 2/2 |
| 28 / Pixel_3 | 40/40 | Меню 100%/150%: 2/2 |
| 32 / Pixel_6_Pro | 40/40 в полном повторе | Меню 100%/150%: 2/2; первый основной 39/40 сохранён |
| 36 / Medium_Phone_API_36 | 40/40 | Меню 100%/150%: 2/2 |
| 37 / MMover_API_37 | 40/40 | Шрифт 150% 21/21; demo-реклама 2/2; меню 100%/150%: 2/2 |

В принятых наборах **254 успешных запуска Android-тестов**, без пропущенных тестов в этих успешных наборах. JVM **81/81**, из них 27 новых проверяют пороги, календарные дни, повторы, скользящий год, таймауты, ошибки, устаревшие callbacks, lifecycle и сохранение отказа. Android RuStoreReviewTest содержит 11 новых сценариев: реальные клики MainActivity, учёт сеансов, остановка в циклическом ожидании, фон, повторный старт, другое окно/настройки, пересоздание, сохранение старого отказа, перевод пункта меню, пауза после рекламы, реальный SDK без установленного RuStore. Для времени и успешного ответа SDK в проверках условий используются управляемые тестовые зависимости; пороги в production не сокращены.

После полной матрицы визуальная проверка выявила многоточие в длинной подписи меню при шрифте 150% на маленьком экране. Изменены только две строки: RU «Страница в RuStore», FR «Page sur RuStore»; добавлен assertion отсутствия ellipsis. Логика приложения после полной матрицы не менялась. APK/AAB пересобраны, повторены JVM/lint, а на финальном APK выполнены отдельные проверки меню со шрифтами 100% и 150% на каждом из пяти API — **10/10**. Хеши APK полной матрицы сохранены отдельно в code-matrix-artifact-hashes.json; окончательные после сокращения подписей — в build-artifact-hashes.json. Полные 40 сценариев после изменения только подписей повторно не запускались.

**Граница проверки:** на AVD нет клиента RuStore и авторизованного аккаунта. Реально вызван requestReviewFlow и проверено тихое завершение при отсутствии магазина; успешная подготовка/завершение формы проверены через тестовую границу SDK. Само нативное окно с действующим аккаунтом и отправка оценки не проверялись. Для ручной проверки нужны актуальный клиент RuStore с авторизацией, опубликованное приложение и совпадающие applicationId/подпись. Необходимо использовать существующую подпись опубликованной версии; обычный debug APK не подтверждает этот сценарий. Основания: [официальный SDK 10.5.2](https://www.rustore.ru/help/sdk/reviews-ratings/kotlin-java/10-5-2) и [требования официального примера](https://github.com/rustore-dev/rustore-sdk-review-example#условия-работы-sdk-оценок-и-отзывов).

Успешны assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug, assembleRelease и bundleRelease, включая R8/resource shrinking. Android Lint: **0 ошибок / 84 прежних предупреждения**, новых нет; было 88. Идентификатор com.divinegames.mmover, версия 2.01/201, minSdk 24, target/compile 37, рекламные ID, платёжные настройки и настройки подписи сохранены. Yandex Mobile Ads остался 8.6.0. RuStore Review создаётся лениво, только при наступлении условий. Нет предварительного опроса, вознаграждения за оценку или автоматического открытия браузера. Старый stop_click_count больше не используется и не преобразуется в вымышленные сеансы. Состояние review_prompt сохраняется при обновлении приложения и обычном backup.

Первые неудачные прогоны не удалены и не включены в итоговую сумму: API 37 до исправления ожидания UI — 38/40; API 32 — 39/40 (жест ползунка, точная причина не установлена, полный повтор успешен); сетевой тест API 25 и его повтор — по 1/2 (Yandex network error, код 3). Последняя сетевая проверка API 25 остаётся неуспешной: SDK инициализирован, но баннеры/rewarded не загрузились за 90 секунд. На API 37 загрузка прошла. Дополнительная диагностика API 25: HTTP proxy не задан, yandex.ru разрешается в IP; ICMP-ответа нет. Это не устанавливает причину HTTP/SDK-ошибки. Production-код настроек и старый SettingsLayoutTest не изменялись. Повтор API 32 использовал те же APK и assertions. Эмуляторы запускались последовательно с -read-only -no-snapshot; временные изменения настроек не сохранялись в AVD. Эталон MouseMover не изменялся, существующие незакоммиченные файлы переноса сохранены. Коммит, push, подпись ключом публикации и загрузка в RuStore не выполнялись.

Артефакты: artifacts/core-fixes-2026-10-24/rustore-review-2026-10-25/ (исключены из Git). Исходные хеши и before/, compile.log, build.log, final-build.log, labels-final-build.log, test-harness-build.log, final-lint.xml, lint-delta.json, release-dependencies.log, merged-manifest.xml, unit-summary.json, test-summary.json, build-artifact-hashes.json, code-matrix-artifact-hashes.json, source-change-audit.json; каталоги API с runtime-version, instrumentation и logcat, снимки меню; run-matrix-final.ps1, run-api32-retry.ps1, run-api25-demo-retry.ps1 и run-menu-final.ps1 для воспроизведения.


## Предупреждения Android Studio — 25.10.2026 (правки и проверки завершены)

До изменений Gradle help и prepareKotlinBuildScriptModel завершились успешно. Alias rustore-review присутствует в каталоге, сгенерированный LibrariesForLibs содержит getRustore()/getReview(); ошибка IDE Unresolved reference rustore при конфигурации Gradle не воспроизводится. Подключение SDK 10.5.2 корректно, менять зависимость не требуется. После изменений нужен Sync Project with Gradle Files в Android Studio; выполнение этой UI-команды пока не подтверждено.

Для централизованных repositories/FAIL_ON_PROJECT_REPOS и enableSplit=false добавлено точечное Kotlin @Suppress("UnstableApiUsage"). Эти документированные API всё ещё помечены Incubating поставщиками; прежний noinspection у enableSplit заменён аннотацией. Поведение репозиториев и упаковка всех языков сохраняются. Удалены неиспользуемые TAG/имя исключения и недостижимая ветка API < 24. Обе Uri.parse заменены на toUri. Доступ к вибрации типизирован: VibratorManager.defaultVibrator на API 31+, Vibrator на API 24–30, безопасная обработка отсутствующего сервиса; рисунок вибрации и её остановка сохранены. В двух английских строках заменено ... на ….

Проверки: сборка debug/androidTest/release/AAB, JVM, lint; целевые runtime-проверки на API 25 и 37. Исходники до правок и логи: artifacts/core-fixes-2026-10-24/ide-warnings-2026-10-25/. Идентификаторы, версии SDK, реклама, платежи и подпись не меняются; эталон MouseMover не затронут.


Итог текущего исправления:

| Пункт | Результат |
| --- | --- |
| settings.gradle.kts: четыре UnstableApiUsage | Локальная аннотация Kotlin на блоке dependencyResolutionManagement; централизованные репозитории и FAIL_ON_PROJECT_REPOS сохранены. |
| app/build.gradle.kts: enableSplit | Комментарий noinspection заменён на @Suppress("UnstableApiUsage") у присваивания; enableSplit=false сохранён. |
| app/build.gradle.kts: Unresolved reference rustore | Не воспроизводится в Gradle до и после правок. libs.rustore.review и каталог корректны, dependencyInsight подтверждает ru.rustore.sdk:review:10.5.2. Требуется обновление модели IDE через Sync Project with Gradle Files; фактическое исчезновение подсветки в Android Studio не проверено. |
| MainActivity: TAG / SDK_INT >= 24 / ex | TAG удалён, locale берётся напрямую через locales[0], исключение обозначено _. |
| MainActivity: Uri.parse (включая повтор одной инспекции) | В обоих местах используется String.toUri(); адреса сохранены. |
| MainActivity: Context.VIBRATOR_SERVICE и redundant qualifier | Строковый deprecated API удалён в обоих местах. VibratorManager.defaultVibrator на API 31+, типизированный Vibrator на более старых API. |
| strings.xml: две TypographyEllipsis | Оба многоточия заменены на символ …; текст и placeholders сохранены. |

Успешны assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug, assembleRelease, bundleRelease, prepareKotlinBuildScriptModel и отдельный dependencyInsight для Review. JVM: 81/81, без пропусков. Android Lint: 0 ошибок / 78 предупреждений вместо 84; новых предупреждений нет. Удалены ObsoleteSdkInt (1), TypographyEllipsis (2), UseKtx (3, включая дублирование диагностики на одной строке). IDE-only инспекции не входят в Android Lint: их проверка в открытой Android Studio требует синхронизации и повторного анализа.

API 37 (MMover_API_37): 23/23; API 25 (Small_Phone): 23/23; без пропусков. Выполнены MainFlowTest, CoreUiRegressionTest и RuStoreReviewTest: lifecycle, запуск/остановка движения, настройка вибрации, UI и логика оценки, штатная обработка отсутствующего RuStore. Физическая вибрация и реальная отправка оценки этим прогоном не подтверждаются. Сетевые рекламные тесты не запускались повторно. Первый запуск harness через Windows PowerShell 5 остановился до установки APK/тестов: stderr от ещё offline ADB был трактован как исключение. Повтор выполнен в PowerShell 7, логи первой попытки сохранены в api37-shell-bootstrap. Эмуляторы закрыты, использовались -read-only -no-snapshot.

Изменены четыре файла кода/конфигурации и этот журнал; каталог и все 15 уже существовавших незакоммиченных исходных файлов проверены и сохранены. Пакет, versionCode/versionName, target/compile/min SDK, рекламные идентификаторы и параметры подписи не менялись. Отчёты: build.log, model-before.log, rustore-dependency.log, unit-summary.json, lint-before.xml, lint-after.xml, lint-delta.json, android-summary.json, source-audit.json, build-artifact-hashes.json и каталоги API в artifacts/core-fixes-2026-10-24/ide-warnings-2026-10-25/. Коммит и push не выполнялись.

Справка: [синхронизация Android Studio с Gradle](https://developer.android.com/build#sync-files), [инспекция UnstableApiUsage](https://www.jetbrains.com/help/inspectopedia/UnstableApiUsage.html), [VibratorManager/defaultVibrator с API 31](https://developer.android.com/reference/android/os/VibratorManager#getDefaultVibrator()).


## Удаление пункта страницы RuStore — 25.10.2026

По запросу пользователя удалён пункт «Страница в RuStore» из main_menu.xml, ветка обработчика и openRuStorePage в MainActivity. Удалены ставшие ненужными menu_rustore и store_client_not_found во всех четырёх локализациях. Проверка старого never_show_rating в RuStoreReviewTest сохранена, удалены только проверки убранного пункта меню и относящиеся к ним imports. AGENTS.md приведён в соответствие с интерфейсом. Автоматическая нативная оценка, её условия и SDK не изменены. Ссылка RuStore в функции «Поделиться» сохранена. Выполняются обязательные сборки debug/androidTest/release, JVM и lint. Исходные файлы и логи: artifacts/core-fixes-2026-10-24/remove-rustore-menu-2026-10-25/.

Итог: assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug, assembleRelease и bundleRelease успешны. JVM 81/81; lint 0 ошибок / 78 предупреждений, новых нет. Проверен упакованный XML меню в debug APK: ровно четыре пункта (контакты, поделиться, FAQ, настройки). Android-тесты с обновлённой проверкой отказа скомпилированы; эмуляторы для этого удаления пункта не запускались. Хеши ReviewPolicy/ReviewController/PreferenceReviewStore/RuStoreReviewGateway, рекламного контроллера, конфигурации сборки и всех существующих app/release файлов совпадают с исходными. Автоматическая оценка и подготовленные пользователем release-файлы сохранены. Проверки: build.log, lint-before.xml, lint-after.xml, packaged-menu.txt, summary.json, preserved-hashes.json.


## Диагностика реального телефона — 28.10.2026

По запросу пользователя проверен подключённый Samsung SM-S928B, пакет com.divinegames.mmover. На устройстве установлена версия **2.00 / 200, targetSdk 35**; подготовленный локальный app/release/app-release.apk — **2.02 / 202, targetSdk 37**. Android сообщает firstInstallTime и lastUpdateTime 28.10.2026 08:44:37 (Europe/Berlin), installerPackageName=com.sec.android.app.samsungapps. RuStore установлен, версия 1.112.0.4; авторизация аккаунта не считывалась.

В доступном logcat нет записей тега RuStoreReview и ошибок review/авторизации в текущем процессе MMover. Отсутствие записей само по себе не доказывает отсутствие прошлых ошибок. Дополнительно снята копия установленного base.apk: присутствуют stop_click_count, never_show_rating и ресурсы старого rate_dialog; отсутствуют review_prompt, next_request_at, sessions_at_attempt, RuStoreReview и RuStoreReviewExists. В локальном APK 2.02 новые маркеры присутствуют, старого диалога нет. Установленная 2.00 не выполняет новую интеграцию оценки и её 24-часовое ограничение. Ошибка авторизации нового SDK на этой установленной сборке не подтверждена.

Прямое чтение private SharedPreferences невозможно: release-приложение не debuggable, run-as отклонён штатной защитой Android. Обход защиты, очистка данных и переустановка не выполнялись. Сертификаты подписи установленного APK и локального APK 2.02 совпадают (проверено apksigner); для дальнейшего теста подходит обновление 2.02 поверх установленного пакета. На телефон ничего не устанавливалось, состояние приложения и logcat не сбрасывались. Продукционный код не менялся.

Артефакты: artifacts/core-fixes-2026-10-24/review-phone-2026-10-28/ — installed-base.apk, installed-package.txt, review-log.txt, installed-signature.txt, local-signature.txt, apk-comparison.json, diagnostic-summary.json. APK скопирован только для анализа; данные пользователя не извлекались.


### Обновление реального телефона до 2.02 — 28.10.2026

По прямому запросу пользователя выполнен adb install -r для app/release/app-release.apk (SHA-256 6b55ce0016b582f7a82ccbef0c0160197108b21f565eebf71af9d8f7d85ee751). Установка Success: versionName 2.02, versionCode 202, targetSdk 37. firstInstallTime 28.10.2026 08:44:37 и ceDataInode 664027 сохранены, lastUpdateTime 08:59:37. Удаление приложения и очистка данных не выполнялись.

После разблокировки пользователем проверен главный экран и проведён контрольный сеанс Start → Stop длительностью 163.6 секунды, включая автоматическое ожидание. UIAutomator возвращал устаревшее дерево SystemUI; действия проверены по актуальным screenshot. Во время контрольного сеанса нет onPause или AndroidRuntime-ошибок в выбранных логах процесса. Через 18 секунд после ручного Stop форма RuStore не появилась, экран показывает Start. Ошибок RuStoreReview, включая авторизацию, в доступном логе нет. Рекламные объявления не нажимались.

Показ нативной формы/успешный ответ SDK пока не подтверждён: release пишет только ошибки SDK, не причины отказа policy. Фактические sessions/usage_ms/next_request_at/never_show_rating напрямую недоступны (release не debuggable). Пустой лог не доказывает успешную авторизацию или отсутствие 24-часовой паузы. Сеансы 2.00 не переносятся из stop_click_count; один проверенный сеанс текущего дня не подтверждает пороги 3 сеанса / 10 минут / 2 календарных дня. Условия показа и пользовательские данные не сбрасывались. На телефоне оставлена 2.02 с остановленным движением.

Артефакты в artifacts/core-fixes-2026-10-24/review-phone-2026-10-28/update-2.02/: install.txt, package-before.txt, package-after.txt, control-session.json, app-lifecycle-review.txt, app-after-stop.txt, review-after-stop.txt (пустой), verification-summary.json и screenshot до/во время/после сеанса. Код и release-файлы на компьютере не менялись.


## MMover Test: прототип приглашения — 29.10.2026

По запросу пользователя добавлен build type reviewTest, initWith(debug), applicationIdSuffix .reviewtest, versionNameSuffix -review-test. Отдельные название MMover Test, иконка и launcher в src/reviewTest. Основные src/main, production ID/подпись/настройки рекламы/нативный сценарий не меняются. Тестовый экран открывает собственное приглашение вручную без сеансов и пауз; переключатель темы, EN/RU/DE/FR, скроллируемые макеты. Кнопка приглашения открывает страницу опубликованного com.divinegames.mmover через RuStore, с HTTPS fallback; отсутствие обработчиков обрабатывается сообщением. Никаких оценок автоматически не отправляет. Инструкция MMOVER_TEST_RU.md. На телефон не устанавливаем по прямому указанию пользователя. Начаты сборка, lint и проверка упаковки/эмулятора. Исходные хеши и логи: artifacts/core-fixes-2026-10-24/review-test-2026-10-29/.

Итог проверки: assembleReviewTest, lintReviewTest, assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug и assembleRelease успешны. JVM 81/81, без пропусков. Lint: debug 0 ошибок / 79 предупреждений, reviewTest 0 / 78; в новых исходниках reviewTest предупреждений нет. Новое относительно сохранённого debug-отчёта уведомление сообщает о доступности AGP 9.5.0 (зависимости в этой задаче не обновлялись).

Проверены реальные упакованные APK (aapt2 и DEX): reviewTest имеет пакет com.divinegames.mmover.reviewtest, версию 2.02-review-test / 202, отдельный launcher ReviewPreviewActivity. Debug/release сохраняют com.divinegames.mmover, 2.02 / 202 и SplashScreenActivity; код и ресурсы прототипа в них отсутствуют. Все 160 исходных файлов src/main и app/release из контрольного списка имеют прежние SHA-256. Существующие незакоммиченные файлы сохранены.

Ручной автоматизированный UI-прогон только на изолированных эмуляторах (-read-only -no-snapshot): API 37 — оба APK установлены одновременно; повторный показ/закрытие, светлая/тёмная темы, шрифт 150%, восстановление открытого диалога при смене конфигурации, EN/RU/DE/FR, размер планшета 1600×2560 при 240dpi, отсутствие обработчиков ссылки (окно остаётся, процесс жив). При отсутствии RuStore отправляется HTTPS intent в Chrome; Chrome показал первичную настройку, загрузка страницы магазина и запуск реального приложения RuStore на эмуляторе не подтверждены. Оценки не отправлялись. API 25 Small_Phone — обе темы, закрытие Back, повторный показ, шрифт 150%; длинное содержимое прокручивается, обе кнопки доступны и «Не сейчас» работает. Первоначальный запуск AVD не дал доступного ADB, повтор с -gpu swiftshader -feature -Vulkan загрузился; это сбой подготовки эмулятора до проверки приложения. Crash buffers обоих прогонов пусты. Эмуляторы закрыты; API 28/32/36 для изолированного прототипа повторно не прогонялись. Физический телефон не изменялся, установка на него не выполнялась.

Инструкция для самостоятельной сборки и редактирования дизайна: MMOVER_TEST_RU.md. Артефакты: build.log, build-review-final.log, packaging-summary.json, ui-summary.json, unit-summary.json, исходный/итоговые lint XML, manifests/badging и снимки экранов в artifacts/core-fixes-2026-10-24/review-test-2026-10-29/. Коммит/push не выполнялись.


## Диагностическая сборка нативной оценки — 30.10.2026

По запросу пользователя добавлен вариант reviewDiagnostic: тот же com.divinegames.mmover / versionCode 202, initWith(release), без debug-подписи и без debuggable; минификация выключена для читаемых имён ошибок. Диагностическая стартовая панель вызывает настоящий requestReviewFlow → launchReviewFlow; отображает этап/ошибку, доступна кнопка обычного MMover. Ручной путь обходит только локальные условия, не меняет ReviewStore, не открывает ссылку магазина и не имитирует форму. Чтение сохранённых счётчиков/24-часовой паузы, защита от дублей и поздних callbacks, отмена подготовки при потере фокуса/уходе, timeout 15 сек, ViewModel для конфигурационных изменений. Production src/main и предыдущий reviewTest не редактировались. Подготовлена MMOVER_DIAGNOSTIC_RU.md с инструкцией подписать существующим ключом через Android Studio. На телефон установка запрещена пользователем и не выполняется. Начаты проверки; исходные хеши и логи в artifacts/core-fixes-2026-10-24/review-diagnostic-2026-10-30/.

Итог: assembleReviewDiagnostic, testReviewDiagnosticUnitTest, lintReviewDiagnostic, assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug, assembleRelease и assembleReviewTest успешны. JVM: debug 81/81, reviewDiagnostic 91/91 (включая 10 новых тестов ручного контроллера); пропусков/ошибок нет. Проверены отсутствие автозапроса/дублей, отмена при уходе, timeout, поздние ответы, завершение нативного сценария в фоне, классы ошибок prepare/launch, синхронное исключение, закрытие контроллера. Для нового build type включён HostTestBuilder.UNIT_TEST_TYPE через публичный Android Components API: AGP исходно не создавал эту задачу. Lint: debug 0 ошибок / 79 предупреждений, reviewDiagnostic 0 / 78; новых предупреждений в диагностических исходниках нет. Удалён пустой super.onCleared, финальный APK пересобран.

API 37 MMover_API_37, read-only/no-snapshot: обычный debug APK → диагностическая копия → обычный debug APK, каждый раз install -r, без удаления. Только для эмулятора создана отдельная копия диагностического APK с debug-подписью в ignored artifacts; APK для пользователя остаётся unsigned и должен быть подписан прежним release-ключом через Android Studio. Подтверждены тот же пакет/versionCode и прежний firstInstallTime. Реальная кнопка SDK вернула requestReviewFlow: RuStoreNotInstalledException, показано русское пояснение. Проверены светлая/тёмная темы, шрифт 150%, прокрутка, сохранение результата при конфигурационном пересоздании. Настройки active_duration=17, movement_speed=444, язык RU и старый отказ сохранены. SHA-256 файла review_prompt.xml совпал после обновления/ручного запроса/возврата: 31 сеанс, 60 минут, flags и 24-часовой deadline не изменились. Первое сравнение XML учитывало преобразованные Windows ADB переводы строк; заменено сравнением SHA-256 файла на устройстве. Изначальное тестовое значение active_duration=73 выходило за штатный диапазон 1–20 и нормализовалось Android Preference до 20; окончательный прогон выполнен с допустимым 17 и прошёл. Код настройки таймера не менялся.

Показ настоящей формы/отправка оценки на авторизованном RuStore этим прогоном не подтверждаются: на эмуляторе магазина нет. На физический телефон ничего не устанавливалось и его данные не читались. API 25/28/32/36 в этой задаче повторно не запускались. Эмулятор закрыт. Проверка упаковки aapt2/DEX: диагностика присутствует только в reviewDiagnostic; основной пакет com.divinegames.mmover / 202 / 2.02, старый reviewTest и его пакет сохранены. reviewDiagnostic не debuggable и не testOnly. Все 209 исходных файлов app/src, app/release и пользовательского app/reviewTest, существовавших до работы, сохранили SHA-256. Пароли и production-ключ не запрашивались и не добавлялись в конфигурацию.

Артефакты: verification-summary.json, device-summary.json, native-sdk-result.txt, native-sdk-log.txt, diagnostic-controller-tests.xml, build-final.log, build-lint-final.log, lint XML, manifest/badging и screenshot в artifacts/core-fixes-2026-10-24/review-diagnostic-2026-10-30/. Инструкция самостоятельной подписи/обновления/возврата — MMOVER_DIAGNOSTIC_RU.md. Commit/push не выполнялись.

## Ручная оценка на экране ЧаВо — 30.10.2026

По прямому запросу пользователя добавлена кнопка «Оценить приложение» в основном InfoActivity, только для FAQ. Настоящий RuStoreReviewGateway, без магазина/ссылки/своей формы. Ручное нажатие обходит локальную eligibility; записывает обычные requestStarted/launchStarted, чтобы отложить автоматические напоминания. Сеансы, активность, настройки и legacy-отказ не сбрасываются. Completion не помечает оценку; только RuStoreReviewExists помечает alreadyReviewed. Защита от повторных нажатий/поздних ответов, отмена подготовки при уходе/потере фокуса, timeout 15 сек; запущенная форма принадлежит SDK. Неудача отображается под кнопкой (EN/RU/DE/FR), без второго диалога. На телефон ничего не устанавливается. Начаты JVM, сборки/lint и проверки эмуляторов; артефакты: artifacts/core-fixes-2026-10-24/faq-review-2026-10-30/.

Итог: добавлена прокрутка к пояснению ошибки, чтобы на маленьком экране результат нажатия был сразу виден. Финальные assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug, assembleRelease, assembleReviewDiagnostic и testReviewDiagnosticUnitTest успешны. JVM: основной вариант 93/93 (12 новых проверок ручного контроллера), диагностический 103/103. Lint: 0 ошибок, 79 прежних предупреждений; сравнение с предыдущим lint XML не нашло новых предупреждений.

Инструментальные проверки на изолированных read-only/no-snapshot эмуляторах: API 25 и API 37 — по 20/20 (FaqReviewTest, HelpScreensTest, RuStoreReviewTest). На API 37 дополнительно 4/4 на планшетном экране 1600×2560 / 240dpi, тёмная тема, шрифт 150%. После добавления автопрокрутки финальный APK повторно прошёл FaqReviewTest и проверку EN/RU/DE/FR: API 25 Small_Phone с шрифтом 150% — 4/4, API 37 — 4/4. Проверены кнопка после раскрытия вопросов и пересоздания, отсутствие на иных информационных экранах, настоящий ответ SDK без установленного RuStore, понятное видимое пояснение без ручной прокрутки, повторное нажатие, отсутствие автозапроса при открытии FAQ, сохранение сеансов/активности/legacy-отказа и старых флагов. Авторизованный RuStore и реальная отправка оценки этими эмуляторами не проверялись. На физический телефон ничего не устанавливалось, оценки не отправлялись. API 28/32/36 в этой задаче повторно не запускались.

Оба эмулятора закрыты. Техническая деталь очистки стенда API 25: исходный font_scale был не задан (null), попытка восстановить его через settings put null была отклонена Android; закрытие read-only/no-snapshot AVD отбросило временные изменения. Production-код к этому сообщению Settings Provider отношения не имеет.

Проверка APK aapt2: кнопка включена в обычные debug/release, пакет com.divinegames.mmover, версия 2.02 / 202, launcher SplashScreenActivity сохранены. Для установки на телефон нужно самостоятельно собрать подписанный обычный release прежним ключом и поставить поверх текущей версии без удаления; диагностический вариант для кнопки не нужен. Рекламные настройки, платежи, подпись и остальные существовавшие исходники сохранены. Из прежних файлов app/src изменены только InfoActivity.kt, activity_info.xml и HelpScreensTest.kt; новые файлы — ручной контроллер, переводы и его тесты. Существующие пользовательские app/release, app/reviewTest и оба тестовых варианта не редактировались.

Логи, screenshots, unit XML, lint XML, verification-summary.json, packaging-summary.json и device-summary.json сохранены в artifacts/core-fixes-2026-10-24/faq-review-2026-10-30/. git diff --check прошёл, commit/push не выполнялись.

## Повторная ручная оценка и переход в RuStore — 30.10.2026

Пользователь попросил повторный показ после закрытия и бонус месяц без рекламы. По документации RuStore частоту нативной формы ограничивает магазин; SDK launchReviewFlow возвращает Unit, а не признак отправленной оценки. Правила RuStore, раздел 7.3, запрещают бонусы в обмен на оценку. Обещание и выдача месяца без рекламы не добавляются; рекламная логика не меняется. Текст SDK не настраивается: короткая просьба оформлена на ЧаВо рядом с кнопкой, EN/RU/DE/FR. Скриншот нового сбоя в сообщении отсутствовал, физический телефон по ADB не подключён; причина конкретного сбоя пока не подтверждена логом устройства.

Пользователь явно выбрал открывать страницу MMover, когда RuStore ограничивает нативную форму. Добавлен переход только ручной кнопки при RuStoreRequestLimitReached, только в активном окне; прямой rustore URI с пакетом ru.vk.store, затем официальная HTTPS-страница при отсутствии обработчика. RuStoreReviewExists сохраняет известный флаг, следующий ручной запрос останавливается без SDK. Простое закрытие не считается оценкой и не запрещает следующий ручной запрос. Ошибки магазина/авторизации/устаревшей версии различаются только для этой кнопки. Автоматический gateway по умолчанию, условия и паузы не изменены. Начаты проверки. Источники: https://www.rustore.ru/help/sdk/reviews-ratings/kotlin-java/10-5-2 ; https://www.rustore.ru/help/sdk/rustore-deeplinks ; https://www.rustore.ru/help/developers/publishing-and-verifying-apps/requirement-apps .

Итог: assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug, assembleRelease, assembleReviewDiagnostic, testReviewDiagnosticUnitTest успешны. JVM debug 104/104, reviewDiagnostic 114/114. Добавлены проверки немедленного повторного запроса после закрытия, блокировки подтверждённой оценки, перехода ровно один раз на нажатие при quota, отсутствия неожиданной навигации после ухода в фон/при позднем ответе, отсутствия обработчика страницы и различения реальных типов исключений SDK. Автоматическая классификация ошибок по умолчанию сохранена отдельной проверкой. Lint: 0 ошибок, 79 прежних предупреждений; новых нет.

Инструментальные тесты: API 25 и 37 — по 22/22 (новая ManualReviewNavigationTest, FaqReviewTest, HelpScreensTest, прежняя RuStoreReviewTest). Дополнительно по 6/6: API 37 планшет 1600×2560 / 240dpi / тёмная тема / шрифт 150% и API 25 маленький экран / шрифт 150%. Проверены RU/EN/DE/FR, доступность кнопки и сообщения после прокрутки, восстановление FAQ, повторный переход и отсутствие перехода для известной оценки. Настоящий SDK без RuStore возвращает отдельное понятное сообщение об отсутствии магазина. Переход в RuStore проверен перехватом native URI через ActivityMonitor, без запуска реального магазина/аккаунта и без отправки отзывов; работа открывшейся карточки на авторизованном телефоне остаётся пользовательской проверкой. Crash buffers пусты. Временные настройки восстановлены, оба read-only/no-snapshot эмулятора закрыты. API 28/32/36 в этой задаче повторно не запускались.

Пакет, versionCode 202 / versionName 2.02, launcher и подпись в конфигурации сохранены. Текущий app/release/app-release.apk пользователя и остальные существующие файлы вне перечисленного diff сохранили исходные SHA-256; подписанный APK не перезаписывался. Native SDK, реклама и все настройки автоматического запроса сохранены; только ручная кнопка включает detailedErrors и переход на страницу при quota. Текст формы SDK и метаданные приложения в консоли RuStore/Google Play не изменялись. Просьба об отзыве находится в карточке «Поддержите MMover» на ЧаВо; обещания месяца без рекламы нет, механизм бонуса не добавлен. Для установки собрать обычный release прежним ключом и установить поверх текущего без удаления. На телефон ничего не устанавливалось.

Отчёты: verification-summary.json, device-summary.json, packaging-summary.json, JVM XML, lint XML, build.log и screenshots в artifacts/core-fixes-2026-10-24/review-repeat-2026-10-30/. git diff --check успешен. Commit/push не выполнялись.


## Оформление кнопки оценки — 30.10.2026

Запрос: Mouse Mover с заглавными M во всех текстах приглашения EN/RU/DE/FR, более заметная кнопка со звёздами; месяц без рекламы отложен. Сопоставлены текущие FAQ, локализации, дневная/ночная палитры и существующие проверки. На основе Material Buttons и Android Accessibility выбраны золотистая заливка, декоративная звезда с искрами, native ripple/elevation, 64dp минимальная высота, гибкая высота и контрастный текст; карточка с мягким градиентом. Вечно повторяющихся анимаций нет. Все пять упоминаний бренда в каждом manual_review_strings.xml заменены на Mouse Mover. Состояние disabled имеет отдельные цвета. Логика RuStore и монетизация не изменяются. Проверки сборок/lint и визуальная проверка на эмуляторах начаты; телефон не используется.

Источники: https://github.com/material-components/material-components-android/blob/master/docs/components/CommonButton.md ; https://developer.android.com/design/ui/mobile/guides/foundations/accessibility . Артефакты: artifacts/core-fixes-2026-10-24/review-button-design-2026-10-30/.


Итог: assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug, assembleRelease успешны. JVM: 104/104. Lint: 0 ошибок, 79 прежних предупреждений, новых нет. Существующие Android-тесты на API 37: 22/22 (FAQ, навигация ручной оценки, все локали, автоматический RuStore). Дополнительная проверка всех четырёх языков: API 37 тёмная тема телефона 1/1; API 37 планшет 1600×2560 / 240dpi / тёмная тема / шрифт 150% 1/1; API 25 Small_Phone / шрифт 150% 1/1. Crash buffers пусты. Визуально просмотрены снимки, кнопка доступна, текст переносится без обрезания. Контраст текста и значка проверен для normal/pressed/disabled в обеих темах (везде >= 4.5:1). Новые unit/UI-тесты для этого изменения ресурсов не добавлялись — использован существующий набор.

Снимки четырёх локализаций и двух тем, логи и verification-summary.json сохранены в каталоге задачи. Логика запроса/повтора RuStore, рекламные настройки, версия/идентификаторы и остальные исходники сохранены; сверка SHA-256 подтверждает отсутствие изменений вне запланированных файлов. Подписанный app/release/app-release.apk пользователя не изменён. Бонусный месяц и обещание бонуса не добавлялись. На телефон ничего не устанавливалось; API 28/32/36 для этой правки ресурсов повторно не запускались. Нативная форма остаётся под управлением RuStore; изменён только блок приглашения на ЧаВо. Commit/push не выполнялись.


## Таймер автоостановки — 30.10.2026

Запрос: значок таймера на плашке стелс-режима, отдельное окно выбора оставшегося времени работы. Сопоставлены MotionController, жизненный цикл MainActivity, затемнение пауз, ReviewController, текущие темы и Android-тесты. План: независимый монотонный deadline общего сеанса (движение + паузы); 1 мин — 23 ч 59 мин, пресеты 15/30/60/120 мин, сохранение только выбранной длительности. Старт запускает отсчёт; Стоп/фон/пересоздание завершают сеанс; изменение во время работы начинает новый отсчёт с применения; выключение таймера не останавливает движение. Автоматическое истечение останавливает motion/vibration/keep-screen-on, не вызывает отзыв и не переносит сеанс в следующий запуск. DialogFragment сохраняет черновик, окно при стелс-паузе возвращает нормальную яркость. Все тексты EN/RU/DE/FR. Проверки: JVM контроллера и регрессия review, Android UI/lifecycle, сборки/lint/release, матрица API 25/28/32/36/37, крупный шрифт/темы/маленький экран/планшет. Телефон не используется. Артефакты: artifacts/core-fixes-2026-10-24/session-timer-2026-10-30/.

Первый прогон API 37: 24/26. Две проверки читали состояние до завершения штатной анимации NumberPicker/доставки обработчика AlertDialog; добавлены ограниченные ожидания фактического результата без ослабления assertions. Остальные проверки, включая автоостановку в паузе, восстановление окна, движение и RuStore, успешны. Визуально проверены RU/EN/DE/FR; подпись готового таймера сокращена, подсказка теперь говорит о запуске движения, чтобы не расходиться с локализованным названием основной кнопки.

API 37: 26/26. API 25 с шрифтом 150%: 25/26, выявлено реальное обрезание стандартной панели действий AlertDialog (видимая высота кнопки 52px при полной 97px). Действия перенесены внутрь прокручиваемой формы: основная кнопка на всю ширину, выключение и отмена ниже. Проверка требует полной доступности кнопок после прокрутки, дополнительно проверяется ширина. Основная кнопка явно приглушена при 00:00. Начаты повторные проверки обновлённого окна.


После переноса действий внутрь ScrollView API 25 / font150 прошёл 26/26, API 37 tablet/dark/font150 — 1/1, API 37 телефон — 26/26. Визуальная проверка выявила перенос последней буквы длинных надписей в половинных кнопках и сокращение немецкого заголовка. Вторичные действия переведены на отдельные строки полной ширины, немецкий заголовок сокращён до Abschalttimer. Добавлены проверки целого заголовка и однострочных надписей действий. Перед продолжением матрицы пересобирается финальная разметка.


Итог таймера: финальные assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug и assembleRelease успешны. JVM 115/115: 10 новых проверок deadline/отмены/повторного запуска/изменения/выключения/закрытия, включая интеграцию MotionController с обычными и стелс-паузами; отдельная регрессия ReviewController для автоматической остановки. Lint: 0 ошибок, 79 прежних предупреждений, новых нет; новый код также без предупреждений компилятора.

Android: API 28, 32, 36 — по 26/26 (SessionTimerUiTest 6, MainFlowTest 9, RuStoreReviewTest 11). На API 25 и 37 сначала прошли по 26/26; после финальной правки ширины кнопок и немецкого заголовка повторены все сценарии таймера — по 6/6. API 25 проверялся на Small_Phone с шрифтом 150%. Дополнительно API 37 планшет 1600×2560 / 240dpi / тёмная тема / шрифт 150% — 1/1, проверка всех четырёх локалей. Подтверждены применение пресетов/своего времени без самозапуска, сохранение настроек и черновика окна, доступность элементов и прокрутки, запрет 00:00, выключение таймера без остановки движения, включение во время работы, автоостановка в паузе, восстановление яркости и снятие keep-screen-on, отсутствие последующего рестарта и запроса оценки. В тестах deadline ускоряется подменой границы часов; сам контроллер и UI используются реальные. Crash buffers пусты, временные настройки эмуляторов восстановлены, read-only/no-snapshot AVD закрыты. Снимки проверены визуально.

Длительность 1 мин — 23 ч 59 мин, пресеты 15/30/60/120 мин. Выбранное время хранится в новом auto_stop_minutes; по умолчанию таймер выключен. Время отсчитывается от запуска движения и включает паузы; применение во время сеанса отсчитывает новый срок от текущего момента. Ручная остановка/уход в фон/пересоздание завершают сеанс, выбранная длительность остаётся для следующего запуска. По истечении движение и вибрация останавливаются, снимается запрет блокировки экрана. Счётчик не является фоновым сервисом и не закрывает процесс приложения. Автоостановка не считается ручным окончанием сеанса для RuStore и не оставляет старый отсчёт review для нового запуска.

Package/version, подпись, реклама/платёжные настройки и прочие исходники сохранены: SHA-256 изменился только у ожидаемых существующих файлов. Пользовательский подписанный app/release/app-release.apk не перезаписывался. На телефон ничего не устанавливалось, эталон MouseMover не изменялся. Отчёты, исходники вспомогательных скриптов и снимки: artifacts/core-fixes-2026-10-24/session-timer-2026-10-30/. Commit/push не выполнялись.


## 2026-10-30 — подписи и группировка плашки таймера

По просьбе пользователя: подпись стелс-режима рядом с переключателем, затем заметный вертикальный разделитель, подпись таймера со значком справа, затем отключение рекламы. «Таймер» и значок — единая кнопка с прежним id и обработчиком; подписи Timer / Таймер / Timer / Minuteur. Группа компактная, без растягивания промежутка между подписью стелс-режима и переключателем. При нехватке ширины допускается перенос подписи стелс-режима, интерактивные элементы сохраняют высоту минимум 48dp. Логика таймера, режима, рекламы, идентификаторы, подпись и preferences не изменяются. Проверки сборки и существующие UI-тесты выполняются отдельно от предыдущей реализации таймера; артефакты: artifacts/core-fixes-2026-10-24/timer-panel-labels-2026-10-30/.


Итог плашки: debug, androidTest и unsigned release собраны; JVM 115/115; lint 0 ошибок, 79 прежних предупреждений, новых нет. Использованы существующие проверки: API 25 / маленький экран / шрифт 150% — 8/8 (таймер и ресурсы переключателя), API 37 — 17/17 (таймер, MainFlow, ресурсы переключателя), API 28/32/36 — по 1/1 (вся плашка и диалог на четырёх языках), API 37 / планшет / тёмная тема / шрифт 150% — 1/1. Снимки проверены визуально. Все элементы доступны, открытие таймера и переключатель работают; новых падений нет. Настройки AVD восстановлены, эмуляторы закрыты. Сравнение SHA-256 исходников: изменены только разметка плашки, четыре файла строк и PORTING_PROGRESS.md. Код таймера/режима/рекламы, package/version и настройки подписи не изменились. Отдельно во время проверок обновились app/release/app-release.apk и mapping.txt (18:47 UTC, после завершения нашей сборки в 18:40 UTC); наши команды эти файлы не записывали, новая сборка оставлена без изменений. На телефон ничего не устанавливалось. Отчёты и снимки: artifacts/core-fixes-2026-10-24/timer-panel-labels-2026-10-30/.


## 2026-10-30 — рекламный доступ к таймеру

Пользователь уточнил: таймер открывается после рекламы, подтверждённая покупка отключения рекламы должна давать постоянный доступ. В текущей RU-сборке платежей нет; кнопка покупки пока информационная. В RewardAccess добавляется проверяемый источник permanentAccess (по умолчанию false, в будущем — только подтверждённая покупка); без интеграции платежей production-доступ остаётся рекламным. Не создавать фиктивные покупки или доверенный boolean из интерфейса.

Таймер получает отдельную награду до конца календарного дня, с отдельными preference keys. Просмотр для таймера не включает stealth; награда stealth не включает таймер. Конфигурацию можно открыть и выключить таймер без рекламы, но применение положительного времени и запуск с настроенным таймером требуют доступа. Отмена/ошибка/закрытие ролика не выдают доступ; RewardSession получает callback конкретной функции и освобождает его после награды/закрытия. Уже разрешённый запущенный отсчёт не отменяется в полночь (иначе движение могло бы остаться без автоостановки); новый запуск или изменение потребуют действующего доступа. После ролика движение не возобновляется самостоятельно: выбранное время применяется, пользователь нажимает «Запустить». Обычное движение без таймера остаётся доступным.

Проверки и артефакты: artifacts/core-fixes-2026-10-24/timer-reward-access-2026-10-30/. Подпись, package/version, ID рекламы и текущие пользовательские файлы сборок сохраняются.

API 25 / шрифт 150% выявил обрезание стандартной панели кнопок rewarded-диалога: 3 UI-проверки не прошли. Общий диалог стелса/таймера переведён на прокручиваемую разметку с полноширинными действиями; проверки должны подтверждать доступность кнопок после прокрутки. Исходный отчёт сохранён в initial-api25-clipped-footer/.


Итог рекламного доступа к таймеру: debug, androidTest и unsigned release собраны; JVM 122/122. Lint: 0 ошибок, 79 прежних предупреждений, новых нет. Проверены отдельные награды таймера/стелса, запрет запуска со старой сохранённой длительностью, отмена/ошибка без награды, свободное отключение таймера, повторное использование до конца дня, истечение доступа, продолжение уже начатого отсчёта после полуночи, отсутствие автоматического запуска после рекламы. Постоянное право и его отзыв проверены через тестовый источник подтверждённой покупки; production-источник по умолчанию false, реальные платежи по-прежнему отсутствуют.

Итоговые офлайн Android-прогоны: API 25 / маленький экран / шрифт 150% — 37/37; API 28, 32, 36 — по 17/17; API 37 — 37/37; API 37 / планшет / тёмная тема / шрифт 150% — 2/2, с EN/RU/DE/FR. Всего 127 успешных офлайн Android-проверок, crash-буферы пусты. Production-реклама не нажималась. Снимки проверены визуально; кнопки общего рекламного диалога доступны через прокрутку и при большом шрифте.

Сетевой прогон API 25 подтвердил реальную награду: demo-видео вызвало onRewarded, открыло только таймер и сохранило выбранные 15 минут; эти assertions прошли до сохранения demo-reward-earned.png. Полный playback-тест НЕ прошёл: demo-окно SDK не закрылось и возврат в Main не подтвердился за 60 секунд. Кнопка закрытия не была видима, Back не завершил показ; dumpsys показывал верхнюю панель SDK с GONE. Такое ограничение demo playback уже отмечалось ранее в этом документе. Проверки отсутствия самозапуска и ручного запуска после награды подтверждены офлайн; за результат живого возврата они не выдаются. См. api25-light-live-instrumentation.log и api25-light-live-timer-access/.

Ограничение живой проверки API 37: SDK загрузил и показал комбинированный demo-блок, но не подтвердил награду за 120 секунд. При нажатии крестика SDK сам показывал предупреждение об отказе от вознаграждения; включение обычных системных анимаций результата не изменило. YandexAds подтвердил корректную интеграцию SDK/rewarded в Logcat. Причина отсутствия награды у этого demo-блока не установлена; этот тест НЕ считается успешным, приложение не выдаёт награду без сигнала SDK. См. api37-light-live-instrumentation.log, live-initial-no-reward.log, live-animation-zero-no-reward.log и снимки. Отдельно исправлена ошибка самого первого API 25 playback-теста: ActivityScenario.getState нельзя вызывать из UI-потока; теперь используется main.lifecycle.currentState. Бизнес-логика приложения при этих повторных сетевых проверках не менялась. Схема обработчиков и demo ID сверены с официальной документацией: https://ads.yandex.com/helpcenter/ru/dev/android/rewarded и https://ads.yandex.com/helpcenter/ru/dev/android/demo-blocks .

Первоначальные 3 падения из-за обрезанного стандартного footer исправлены новой прокручиваемой разметкой. При следующем прогоне API 25 был единичный тайм-аут ActivityScenario.close (PAUSED вместо DESTROYED); итоговый повторный полный прогон прошёл 37/37. Первоначальные отчёты сохранены в initial-api25-clipped-footer/ и api25-activity-close-timeout.log, не заменены итоговыми. Первый прогон API 28 оборвался на соединении ADB без итогового результата; повторный прогон без изменения приложения прошёл 17/17. Лог эмулятора от прерванного запуска сохранён отдельно.

Настройки AVD восстановлены, тестовые эмуляторы закрыты. SHA-256 существующих файлов соответствует списку изменений в verification-summary.json; идентификаторы/версия, настройки подписи и рекламные ID сохранены. Подписанный app/release/app-release.apk нашими командами не перезаписывался. Во время работы APK и mapping.txt в app/release обновились отдельно (19:35 UTC); эти файлы оставлены без изменений. На телефон ничего не устанавливалось. Эталон MouseMover не изменялся. Отчёты, lint, скрипты и снимки: artifacts/core-fixes-2026-10-24/timer-reward-access-2026-10-30/. Commit/push не выполнялись.


## 2026-10-30 — диагностика rewarded: API 25 / API 37

- Артефакты: `artifacts/core-fixes-2026-10-24/rewarded-fix-2026-10-30`; сохранён снимок исходных файлов и незакоммиченных изменений.
- API 37: сбой воспроизведён без instrumentation. Видеодекодер эмулятора `c2.goldfish.h264.decoder` получает `queueCSDInputBuffer failed w/ error 14`, затем `MediaCodec$CodecException`. SDK показывает end card без награды: это не потеря callback приложением. Emulator 37.2.12, образ API 37.0 Google APIs x86_64 rev 7.
- Повтор того же APK с `-feature -HardwareDecoder`: используется `c2.android.avc.decoder`, настоящая награда выдаётся, timer_access_enabled/date сохраняются, stealth не включается. Переключение декодера относится только к запуску тестового AVD, не к телефону или релизу.
- API 25: обычный запуск без instrumentation завершён успешно — demo просмотрено, награда stealth сохранена, переход к end card и закрытие штатным крестиком вернули MainActivity.
- Найдена проблема старого теста закрытия: SDK использует неподписанные иконки перехода/закрытия в два этапа, которые отсутствуют в поиске только по accessibility label/id. Добавлен test-only DemoAdControls для видимой иконки в верхнем правом углу, только после подтверждённой награды, без принудительного finish или подмены SDK callbacks. Неоднозначные цели не нажимаются.
- MainAdsController: добавлены debug-события show/shown/reward/dismissed; production ad IDs и правило выдачи награды не изменены.
- Добавлен `tools/run-rewarded-tests.py`: отдельный emulator-5580, последовательные AVD, восстановление настроек, opt-in demo playback, полный logcat/результаты. Для API 37 временно отключает неисправный host video decoder.
- Сборки debug/androidTest, JVM tests и lint завершились успешно. Повтор завершён; окончательные результаты приведены ниже.


### Итог проверки rewarded

- Дополнительно исправлен `YandexRewardPlaybackTest`: `ActivityScenario.state` вызывает `waitForIdleSync` (проверено в исходниках AndroidX Test Core 1.7.0) и зависает на продолжающемся видео. Возврат теперь проверяется на UI thread по lifecycle, фокусу и завершению fullscreen-сессии, как в тесте таймера.
- API 25, небольшой экран / шрифт 150%: **28/28** — две настоящие demo-награды (таймер и stealth), два штатных закрытия, 26 проверок интерфейса/отмены/сохранения доступа/lifecycle. Финальный прогон полностью автоматический.
- API 37: **26/26** регрессионных тестов; после исправления ожидания отдельно повторены сетевые сценарии, **2/2**, полностью автоматически. В логе подтверждены программный H.264 codec, по два `reward accepted=true` и `dismissed`; ошибки `queueCSDInputBuffer` отсутствуют.
- Итого 56 успешных Android-проверок по уникальным сочетаниям API/сценария, включая 4 настоящих SDK-просмотра; **122/122 JVM**, lint **0 ошибок / 79 прежних предупреждений**, debug и androidTest APK собраны. Crash buffers пусты.
- Промежуточный API 37 mixed-run содержит одну сохранённую ошибку старого ожидания Stealth; для его разблокировки было одно ручное нажатие видимой demo-кнопки. Он не засчитан как успешный сетевой тест: оба live-сценария повторены в `final/` после исправления. Прошедшие 26 UI-сценариев повторно не запускались.
- Награда по-прежнему выдаётся только из настоящего `onRewarded`. Продуктовую логику награды, Yandex IDs, SDK 8.6.0, подпись, платежи, RuStore и настройки пользователей не меняли. SDK/эмулятор обновлять не потребовалось; workaround кодека ограничен тестовым запуском API 37.
- Телефон и эталон MouseMover не затронуты. AVD остановлены, временные настройки восстановлены; исходные посторонние изменения и `app/release` сохранены.
- Повтор: сначала `gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest`, затем `python tools/run-rewarded-tests.py 25 --live-playback` и отдельно `python tools/run-rewarded-tests.py 37 --live-playback`. Запуски последовательные; без `--live-playback` выполняются только offline-проверки.
- Машиночитаемый итог: `artifacts/core-fixes-2026-10-24/rewarded-fix-2026-10-30/verification-summary.json`.
- У долгого финального API 25 прогона ранние события вытеснились из системного кольцевого logcat-буфера; реальные награды/возврат подтверждены assertions live-тестов и скриншотами, цепочка событий также сохранена в предыдущем light-прогоне. Для дальнейших запусков runner сохраняет logcat непрерывно с начала теста, а не выгружает ограниченный буфер в конце.
## 2026-10-31 — разделитель справа от таймера

В activity_main.xml добавлена декоративная перегородка между timerButton и removeAdsButton: 1 × 28 dp, glass_secondary_text, alpha 0.35 — как у существующего разделителя слева от таймера. Элемент исключён из accessibility-навигации. Логика кнопок не менялась.

Проверки: XML разобран, положение и визуальные атрибуты обоих разделителей сверены. Успешно выполнены assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug и assembleRelease. Эмуляторы и физический телефон для этой правки не использовались. Лог сборки: C:\Siniy\Apps\Screens\AI\RU\timer-divider-build.log.


## 2026-10-31 — Android 5.0/5.1, версия 3.00

Реализовано. minSdk снижен с 24 до 21; пользовательские versionName 3.00 / versionCode 300 сохранены. UI-зависимости переведены на версии с фактическим AAR minSdk <=21: Core 1.17.0, AppCompat 1.7.1, Activity 1.10.1, Lifecycle 2.9.4, Material 1.13.0. Yandex 8.6.0, RuStore Review 10.5.2, рекламные ID и настройки подписи не менялись.

RuStore SDK требует API 23: на API 21/22 фабрика возвращает локальную заглушку без загрузки/инициализации SDK. Ручная оценка открывает страницу магазина, автоматическая ничего не открывает. Activity и JobService RuStore отключены ресурсом до API 23; в проверенных AAR нет автоматически запускаемых provider/receiver. Manifest override ограничен шестью этими необязательными библиотеками, остальные библиотеки обязаны реально поддерживать API 21. Исправлены получение локали (API 24) и вибратора (API 23). Артефакты и исходное состояние: artifacts/android5-support-2026-10-31/.


### Реализация и проверка Android 5

- Аудит фактически разрешённых AAR: 103 библиотеки; minSdk выше 21 имеют только шесть изолированных модулей RuStore (23). Для объявленных в manifest компонентов activitylauncher/metrics добавлены прямые зависимости той же версии, чтобы lint проверял их классы. SDK Яндекса и AppMetrica, рекламные ID, настройки подписи, платёжная заглушка и пользовательские preferences сохранены.
- Locale получаем через ConfigurationCompat, Vibrator — ContextCompat; BOOT_COUNT читаем только с API 24, иначе сохраняется прежний консервативный cooldown. Splash bitmap центрируется без layer-list width/height, появившихся лишь в API 23. На API 21/22 статусная строка настроек тёмная для читаемых светлых системных значков.
- Первый запуск API 21 выявил реальную проблему прямого recreate при возврате после смены языка: новый Main оставался PAUSED. ActivityCompat.recreate устранил её; проверка повторена на всей матрице. Ошибки записи скриншотов в первом прогоне были вызваны отсутствием sdcard.img у новых AVD; созданы карты 512 MB. Старые отчёты сохранены в api21-initial, успешный повтор — api21-retest.
- Для AndroidX Preference сохранён android:id/list_container: это обязательный идентификатор layout из самой библиотеки, а не вызов нового системного API. Адресное подавление NewApi соответствует layout Preference 1.2.1; замена ID сломала бы экран настроек.
- Успешны assembleDebug, assembleDebugAndroidTest, testDebugUnitTest, lintDebug, assembleRelease, bundleRelease. JVM: 124/124; lint: 0 ошибок, 85 предупреждений (в том числе предложения обновить UI-библиотеки на версии, требующие более нового Android). APK metadata: com.divinegames.mmover, versionName 3.00, versionCode 300, minSdk 21, targetSdk 37.
- Основная Android-матрица: API 21 — 35/35; API 22, маленький экран и font150 — 35/35; API 25, 28, 32, 36 — по 6/6; API 37, планшет 1600×2560, тёмная тема и font150 — 35/35. Итого 129 успешных проверок. На 21/22/37 выполнен полный выбранный набор Main/таймер/FAQ/настройки/reward UI, на остальных — целевые регрессии нижней границы SDK, шапки, движения, автоостановки и смены языка. Визуально проверены снимки диалогов и доступность кнопок после прокрутки; тесты охватывают EN/RU/DE/FR.
- Дополнительно RuStore: API 21 — 8/8, включая сохранение накопленной активности без запроса нативного SDK, без автоперехода в магазин и без ложного суточного backoff; API 37 — 11/11. Тесты, требующие нативного SDK, ограничены API 23+, а для Android 5 добавлены отдельные проверки поведения.
- API 37: настоящий demo-просмотр Яндекса прошёл 1/1, SDK выдал награду, таймер разблокировался, реклама закрылась и движение само не возобновилось.
- Ограничение сетевой проверки: на API 21 и 22 реклама загружается и открывает end card, но видеоплеер образа сообщает NO_EXCEEDS_CAPABILITIES / Decoder failed: OMX.google.h264.decoder для avc1.64001E. Поэтому два live-теста награды завершились таймаутом; они НЕ засчитаны как успешные. Приложение не упало и не выдало награду без просмотра. Воспроизведение с наградой на реальном Android 5.0/5.1 остаётся непроверенным; возможности декодера зависят от устройства (см. https://developer.android.com/media/platform/supported-formats). Логи и снимок end card сохранены в live-and-review.
- Проверена отдельная копия оптимизированного R8 release APK на API 21: установка, холодный старт, onboarding/Main, окно таймера и настройки без падений. Сеть была отключена до старта, рабочие рекламные объявления не запрашивались. Только эта тестовая копия подписана локальным debug-ключом: release-local-test.apk не предназначен для публикации. Выпускную сборку следует подписывать прежним ключом через Android Studio.
- Первая внешняя release-проверка ошибочно искала ID NumberPicker в виртуальных accessibility-узлах Android 5: окно уже было успешно открыто. Harness теперь нажимает реальный пресет и проверяет изменение отсчёта на 00:15:00. Повтор без изменения APK прошёл; первоначальные снимки/лог сохранены в release-api21, итог — release-api21-retest.
- Все crash buffers пусты. Эмуляторы запускались последовательно с read-only/no-snapshot, временные настройки восстановлены. Телефон, эталон MouseMover и пользовательский app/release не изменялись. Исходные посторонние правки сохранены; commit/push не выполнялись.
- Результаты: artifacts/android5-support-2026-10-31/verification-summary.json, логи сборок, XML/HTML lint, JVM XML, скриншоты, копии исходного состояния и вспомогательные скрипты. Итог: 149 успешных Android-проверок, два отдельно отмеченных неподтверждённых live-просмотра на старых образах; 124 успешных JVM-теста.


## 2026-11-01: пожизненный доступ RuStore

В работе. Сопоставлены текущая RU-архитектура и UI донора MouseMover (только чтение). Переносится полноэкранный адаптивный экран на EN/RU/DE/FR. Pay SDK 11.2.0, BOM 2026.10.01 совместимы с Review 10.5.2; minSdk приложения 21 сохраняется, Pay/provider отключаются ниже API 23 и без настройки Console. Пользователь подтвердил отсутствие Console-настроек и сервера. IDs не выдумываются, покупка до настройки отключена. Локальная проверка через повторный getPurchase не называется серверной верификацией. ONE_STEP, выдача только CONFIRMED нужного NON_CONSUMABLE_PRODUCT, затем отметка ACKNOWLEDGED; анонимная новая покупка запрещена. Оригиналы, хеши и отчёты: artifacts/rustore-lifetime-purchase-2026-11-01/.

### Что настроить в RuStore Console перед реальной проверкой

На 2026-11-01 у приложения нет настроенных данных товара и собственного сервера покупок. UI и локальная интеграция готовы к проверкам, но платёжные компоненты отключены до заполнения обоих публичных идентификаторов. Секретные ключи не добавлены.

1. Подключить монетизацию для российского приложения в Console, если она ещё не подключена. Проверить доступность платежей для приложения.
2. В разделе «Монетизация → Товары» создать один **нерасходуемый / непотребляемый** товар «Без рекламы навсегда», задать цену и оформить его карточку. Для sandbox товар можно оставить неопубликованным, для рабочих покупок его потребуется опубликовать. [Создание товара](https://www.rustore.ru/help/developers/monetization/create-paid-product-in-application).
3. Скопировать числовой ID приложения из URL Console между `apps/` и `/versions`, а также точный `productId` нового товара. Название пакета `com.divinegames.mmover` не заменяет числовой Console ID.
4. Заполнить в **корневом gradle.properties именно MMover** две настройки: `rustoreConsoleAppId` и `rustoreLifetimeProductId`. Сейчас значения намеренно отсутствуют. После Gradle Sync и пересборки SDK и кнопка автоматически станут доступны при корректной цене, доступности платежей и входе в RuStore. Публичные IDs допустимо хранить в проекте; приватный ключ Public API туда добавлять нельзя.
5. Включить в Console тестовые платежи для своего тестировщика. Собрать APK с текущей подписью приложения через Android Studio, не менять keystore. Для подписанного release/diagnostic sandbox APK передать `-PrustoreAllowSandbox=true`; для production оставить false. **Этот флаг только разрешает принимать sandbox-результат. Сам тестовый режим включается в Console, а не Gradle-флагом.** Debug также принимает sandbox, но его обычная debug-подпись может не соответствовать подписи приложения в Console. [Тестовые платежи](https://www.rustore.ru/help/developers/monetization/sandbox), [условия подписи](https://www.rustore.ru/help/guides/payments#условия-приема-платежей).

Версия и подпись не изменялись: 3.00 / 300, `com.divinegames.mmover`. `reviewTest` с отдельным package всегда отключает Pay, даже при заполненных общих IDs. Возврат оплаты использует схему `com.divinegames.mmover.rustore.pay`; менять её отдельно от manifest не нужно. Готовая release-сборка Gradle остаётся unsigned, это не APK для установки поверх телефонной версии.

### Что делает локальная интеграция

Pay SDK 11.2.0 через BOM 2026.10.01 сохраняет Review 10.5.2. Для API 21/22 Pay, imaging provider, платёжная Activity и deeplink Activity отключены; бесплатная работа приложения сохраняется. Покупка доступна с API 23. На API 21/22 экран объясняет ограничение.

Цена берётся из `Product.amountLabel`, пустая цена не подменяется фиксированной. Новые покупки разрешаются только при установленном RuStore и `AUTHORIZED`; проверка повторяется непосредственно перед оплатой. Такой выбор следует [рекомендации RuStore для приложений без истории покупок на своём сервере](https://www.rustore.ru/help/guides/payments#прием-платежей-в-других-магазинах). Не обещаем автоматический перенос анонимной покупки между телефонами. После переустановки нужно войти в тот же аккаунт RuStore и нажать «Восстановить»; фактический сценарий ещё требует sandbox-проверки на двух установках/устройствах.

`LifetimePurchases` принадлежит Application и не держит Activity/View. `LifetimePurchaseDialog` восстанавливается FragmentManager и снимает UI-подписку в onStop. Deeplink и callback покупки только запускают повторный `getPurchase`. Проверяются точные purchaseId/productId, тип NON_CONSUMABLE, invoiceId, sandbox и статус. Доступ выдаётся только при CONFIRMED после успешного commit журнала. Для выбранного ONE_STEP нет confirmTwoStepPurchase/consume; после сохранения доступа вызывается `updateAcknowledgementState(ACKNOWLEDGED)`. Неудачная отметка выдачи повторяется при следующей проверке и не отнимает доступ. [Документация выбранного Pay SDK](https://www.rustore.ru/help/sdk/pay/kotlin-java/11-2-0).

Pending/order ID сохраняются до открытия оплаты и при событиях SDK. Повторная покупка блокируется до разрешения операции. Есть ограниченные повторы проверки и таймауты. Если процесс погиб до получения purchaseId, восстановление ищет существующую покупку через SDK. Пока по сохранённому order нет подтверждённого результата, новый платёж не запускается: кнопка восстановления остаётся доступной. При отсутствии результата в SDK такой редкий случай потребует сверки заказа в Console/будущем сервере.

Ошибка сети, пустой список и неопределённый статус не стирают подтверждённый доступ. Только проверенные REFUNDED/REVERSED конкретной покупки снимают её entitlement. Sandbox-метка сохраняется: тестовый доступ не становится реальным при обновлении на production. Журнал исключён из cloud backup и device transfer; перенос файла preferences не заменяет восстановление через RuStore. Локальные preferences и SDK-проверка не дают защиты собственного сервера от модифицированного APK.

Один entitlement подключён к обоим RewardAccess и MainAdsController. При выдаче освобождаются баннеры, loader, rewarded listeners и расписания; поколение запросов инвалидируется. После возврата покупки free-режим может возобновить рекламу. Даты уже заработанных временных наград сохраняются. Открытие экрана останавливает движение и отменяет автоматическое приглашение к оценке; возвращение не запускает движение само.

### Предложенная серверная проверка, пока не развёрнута

1. Выбрать модель идентификации пользователя собственного сервера. Создавать заказ на сервере и связывать его с этой идентичностью; передавать соответствующие `orderId`/`appUserId` в Pay SDK. Один присланный клиентом invoiceId не доказывает, что платёж принадлежит этому пользователю.
2. Добавить собственный HTTPS endpoint `POST /v1/entitlements/rustore/verify`, принимающий invoiceId/purchaseId. Сервер хранит приватный ключ RuStore вне APK и получает JWE Public-Token. Сервер запрашивает `GET https://public-api-m.rustore.ru/public/v2/invoices/{invoiceId}`; sandbox использует отдельный `/public/sandbox/v2/invoices/{invoiceId}`. [Официальная схема API](https://www.rustore.ru/help/work-with-rustore-api/api-subscription-payment/v2-purchase-invoiceid).
3. Сверять `appId`, `purchaseId`, `order.itemCode`, `order.orderId`, `appUserId` и CONFIRMED с серверным заказом и владельцем. Разделить sandbox/production. Запись entitlement идемпотентна по invoiceId, повторный запрос не создаёт новую покупку.
4. Вставить ответ серверной проверки перед сохранением PaidAccess в `LifetimePurchases.checkPurchase`. Возвращать приложению подписанное сервером подтверждение с версией состояния, хранить его для офлайн-доступа. Сетевой сбой сохраняет уже проверенный доступ; отказ/возврат должен быть отдельным подтверждённым состоянием.
5. Подключить уведомления RuStore и периодическую сверку для возвратов, проверять состояние уведомления повторным запросом RuStore. Отметка выдачи отправляется только после успешного сохранения entitlement. Деплой сервера, ключи и настройка уведомлений в Console остаются отдельной задачей.

### Что ещё проверить вручную в RuStore sandbox

С правильными IDs, подписью и тестовым аккаунтом: получение реальной цены; успешная тестовая оплата; отмена; отсутствие сети; pending и возврат из тестового банка по deeplink; убийство процесса во время оплаты; повторное открытие; повторный тап; восстановление после переустановки и на другом устройстве с тем же аккаунтом; возврат тестового платежа в Console; сохранение временной награды при возврате. Проверить обновление поверх текущей версии телефона с сохранением данных. До подтверждения sandbox не считать реальные платежи проверенными. Реальных списаний, публикации и установки на телефон в этой задаче нет.

Автотесты используют подменный gateway только в test/androidTest. Цена `199 ₽` на тестовых скриншотах иллюстративная; в production её нет. Фактические результаты и пути к скриншотам добавляются ниже после завершения прогонов.

Промежуточная проверка: debug/androidTest и R8 release собраны; 149 unit-тестов проходят, lint 0 ошибок / 85 исходных предупреждений. UI API 37: обычный светлый экран, тёмный, 320x480 dp light/dark, 320x640 dp font160 light/dark, планшет dark/font150 проходят. Все языки и 15 состояний проверены, снимки сохранены в artifacts/rustore-lifetime-purchase-2026-11-01/. Итоговые прогоны API 21: 42 теста, API 22: 8, API 25/28/32/36: по 7, все успешны. В процессе API 37 с полной регрессией; затем офлайн R8 smoke API 21/37. Реальные платежи и Console не проверялись.


### Итог 2026-11-01: завершена независимая часть

- Сборки debug, debugAndroidTest и release/R8 успешны. versionName 3.00, versionCode 300, package com.divinegames.mmover, minSdk 21 / targetSdk 37 подтверждены в release APK.
- 149 unit-тестов, 0 ошибок; из них 25 новых тестов платёжной модели. Lint: 0 ошибок, 85 ранее существовавших предупреждений. Новые предупреждения от переноса устранены.
- Итоговая Android-матрица: API 21: 42 теста; API 22: 8; API 25/28/32/36: по 7; API 37: 44. Все успешны. На API 21 и 37 дополнительно включены MainFlow, Review, RewardedDialog, TimerRewardUi, SessionTimerUi.
- Отдельные UI-прогоны API 37: 6 конфигураций по 4 теста (320x480 dp light/dark; 320x640 dp font160 light/dark; обычный dark; планшет dark/font150). Вместе с итоговой API-матрицей 146 успешных исполнений Android-тестов. Обычный light также проверен в итоговом API 37. Для каждого языка EN/RU/DE/FR проверены 15 состояний, полное отображение текста, отсутствие ellipsis, области действий от 48 dp, max-width 560 dp, повторные insets и пересоздание.
- R8 APK отдельно подписан локальным debug-ключом только для офлайн smoke на AVD API 21 и 37. Пройдены cold start, Start/Main, экран покупки, отключённая покупка без Console, Close/Back/reopen, таймер, настройки. Это не проверка подписи публикации. Исходный unsigned release не изменён.
- Прогоны без crash log. При первых запусках исправлялись тестовые ссылки/кодировка примера цены, ожидание фокуса окна и старый формат dumpsys; результаты финальных прогонов перечислены выше. Последний smoke API 37 использует topResumedActivity и ограниченное ожидание реального старта, а не фиксированную задержку.
- Реальные платежи, signed production SDK с Console, переустановка/смена телефона с аккаунтом и банковский deeplink требуют ручного sandbox-теста после настройки. Собственного backend verifier нет. Никаких реальных списаний, публикации, правок Console, смены ключа или установки на телефон не было.
- Эталон MouseMover не изменён: хеши прочитанных UI-файлов совпадают. Предыдущие незакоммиченные изменения MMover сохранены.

Артефакты: `artifacts/rustore-lifetime-purchase-2026-11-01/`. Итоговые логи: `api-final/`, `ui-final/`, `release-api21/`, `release-api37-retest/`; сводка `instrumentation-summary.json`. Unit XML в `unit-results/`; lint HTML/XML сохранены рядом. Превью: `preview-light.png`, `preview-dark.png`, `preview-small.png`, `preview-font160-pending.png`. 199 ₽ на снимках получены из androidTest gateway, не являются ценой товара в production. Состав изменений: `new-files.json`, `changes-from-session-start.diff`, `changed-source-hashes.json`; хеши APK: `apk-sha256.json`. Настройка Console и схема backend находятся выше в этом разделе.

## 2026-11-25: перенос UX 3.10 из архива

Сопоставление завершено, исходная assembleDebug прошла. Подробная таблица, ограничения и текущий ход работы: PORTING_3_10_PROGRESS.txt. Языки EN/RU/DE/FR плюс системный; российские SDK, ID, версия 3.00/300 и незакоммиченные изменения сохраняются.



### Итог переноса UX 3.10: завершено

Перенесены три шага знакомства, повторная инструкция с FAQ, спокойный фон до
старта, устойчивое положение Start/Stop, быстрый редактор движения/паузы,
пресеты и +/- с удержанием у всех четырёх бегунков. Языки EN/RU/DE/FR сохранены,
добавлен только system. RuStore/Yandex, ID, покупки, награды, таймер и версия
3.00/300 сохранены; эталон не изменялся.

Debug/test APK и unsigned release/R8 собираются; JVM 158/158; lint 0 ошибок,
107 просмотренных предупреждений. Полная UI-матрица API 21/22/25/28/32/36/37
прошла (444 исполнения), после финальных правок Main/Back повторено по 17
проверок на каждом API, все успешны. Дополнительно прошли RU/FR 320dp/200%,
планшет dark и API32 без GMS/Play Store. Найденные дефекты крупного текста
исправлены. Системное уведомление мешало первому no-GMS прогону; повтор
23/23 прошёл после настройки только тестового окружения.

Реальные платежи/боевая реклама/физическая мышь не проверялись, платёжные ID
ещё не настроены. На телефон ничего не устанавливалось. Детали и ограничения:
[PORTING_3_10_PROGRESS.txt](PORTING_3_10_PROGRESS.txt).
Фактические результаты: artifacts/port-3.10-tests/final-evidence/summary.json.
