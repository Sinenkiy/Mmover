# MMover Test

Отдельный вариант сборки в существующем модуле `app`, только для просмотра нашего приглашения перейти на страницу MMover в RuStore. Нативный RuStore Review SDK здесь не вызывается. Это не новая версия для публикации.

## Как собрать

В Android Studio выполните **Sync Project with Gradle Files**, затем в **Build Variants** выберите для модуля `app` вариант **reviewTest** и соберите APK через **Build APK(s)**. Для обычной версии верните `debug` или `release`.

Либо из корня проекта в PowerShell:

```powershell
.\gradlew.bat :app:assembleReviewTest
```

APK: `app/build/outputs/apk/reviewTest/app-reviewTest.apk`.

Пакет: `com.divinegames.mmover.reviewtest`, название: **MMover Test**, собственная иконка с буквой T. Подписывается локальным debug-ключом. Можно установить рядом с `com.divinegames.mmover`: настройки и данные раздельные. Production-ключ не требуется. На телефон автоматически не устанавливается.

## Как проверить

1. Откройте MMover Test и выберите системную, светлую или тёмную тему.
2. Нажмите **«Показать приглашение»**. Повторять можно сразу, без счётчиков и пауз.
3. **«Не сейчас»**, Back и нажатие снаружи закрывают окно.
4. **«Оценить в RuStore»** открывает страницу основного `com.divinegames.mmover` сначала через приложение `ru.vk.store`, при недоступности — через браузер. Если нет ни одного обработчика ссылки, появится сообщение, приглашение останется открытым.
5. Переход ничего не оценивает и не отправляет автоматически.

Реклама, движение и автоматическая нативная оценка не запускаются на тестовом экране. Обычные `debug`/`release` не содержат тестовый экран и его ресурсы. В основной версии остаётся существующий нативный сценарий; этот прототип ещё не включён в него.

## Где менять дизайн

Все файлы прототипа находятся в `app/src/reviewTest/`:

- `res/layout/dialog_review_invitation.xml` — содержимое, отступы и кнопки приглашения.
- `res/values-ru/review_preview_strings.xml` — русские тексты. Также есть EN (`values`), DE, FR.
- `res/values/review_preview_colors.xml` и `res/values-night/review_preview_colors.xml` — светлая и тёмная палитры.
- `res/values/review_preview_styles.xml` — тема и скругление диалога.
- `res/layout/activity_review_preview.xml` — тестовый экран.
- `java/com/divinegames/mmover/reviewtest/ReviewInvitationDialog.kt` — переход в магазин. URL намеренно содержит ID основного приложения, а не ID тестовой сборки.

После правок соберите `assembleReviewTest` снова и установите APK поверх предыдущего MMover Test, не удаляя основное приложение.

Архитектура варианта сборки: https://developer.android.com/build/build-variants
