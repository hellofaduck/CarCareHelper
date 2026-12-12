<p align="center">
  <img src="docs/branding/app-icon.png" width="112" alt="Логотип CarCareHelper" />
</p>

<h1 align="center">CarCareHelper</h1>

<p align="center">
  <strong>Локальный трекер обслуживания автомобиля для Android.</strong><br/>
  История работ, износ расходников, планирование ремонта и напоминания — по дате или по пробегу.<br/>
  English version: <a href="README.md">README.md</a>
</p>

<p align="center">
  <a href="https://github.com/hellofaduck/CarCareHelper/releases"><img src="https://img.shields.io/github/v/release/hellofaduck/CarCareHelper?display_name=tag&sort=semver" alt="Release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/hellofaduck/CarCareHelper" alt="Лицензия"></a>
  <a href="https://github.com/hellofaduck/CarCareHelper/actions/workflows/ci.yml"><img src="https://github.com/hellofaduck/CarCareHelper/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="#"><img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android" alt="Android 8.0+"></a>
  <a href="#"><img src="https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin" alt="Kotlin 2.4"></a>
  <a href="#"><img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4" alt="Compose M3"></a>
  <a href="#"><img src="https://img.shields.io/badge/PRs-welcome-brightgreen" alt="PR приветствуются"></a>
  <a href="https://z.ai"><img src="https://img.shields.io/badge/Made%20with-GLM-4E6BFF?logo=z.ai&logoColor=white" alt="Made with GLM"></a>
</p>

<p align="center">
  <img src="docs/screenshots/01-timeline.png" width="30%" alt="Таймлайн"/> <img src="docs/screenshots/02-parts.png" width="30%" alt="Расходники"/> <img src="docs/screenshots/03-plan.png" width="30%" alt="План"/><br/>
  <img src="docs/screenshots/04-services.png" width="30%" alt="Сервисы"/> <img src="docs/screenshots/05-settings.png" width="30%" alt="Настройки"/>
</p>

## Зачем

Большинство автомобильных приложений требуют облако и аккаунт ещё до первого
экрана. CarCareHelper хранит всё на телефоне: **без аккаунтов, без подписок,
без аналитики и телеметрии — данные о машине не покидают устройство.**

Единственное осознанное исключение — **опциональный самоапдейтер** (см.
[Приватность](#приватность)): по умолчанию выключен, а после включения ходит
ровно на один хост — `api.github.com` — чтобы проверить и скачать обновление
самого приложения.

## Возможности

- **🚗 Мультигараж** — профиль каждой машины (марка, модель, год, VIN, фото СТС
  как вложения в приватном хранилище приложения), быстрый переключатель в шапке.
- **📏 История пробега** — не одно число, а все показания; средний км/день
  даёт прогнозы износа датами («~4 дня при вашем темпе»).
- **📜 Таймлайн** — единая лента всех операций: ТО, ремонт, тюнинг,
  шиномонтаж, запчасти, прочее; разбивка работ/деталей и итоги по каждой записи.
- **🔧 Расходники с износом** — детали с интервалами по км и/или времени;
  процент износа, остаток в км/датах, прогноз; правила повтора сами
  планируют следующую замену; потоки «Заменить»/«Снять» с полным архивом.
- **🛞 Комплекты шин** — сезоны, статусы установлены/ожидают/сняты, пробег
  накапливается только пока комплект установлен, полная история переобувок.
- **⏰ Напоминания** — пороги износа (80/95/100%), окончание страховки
  (30/14/3 дня), плановые ТО, опциональные проверки уровня масла с трендом
  расхода; «Отложить» / «В календарь» / «Скрыть» у каждого напоминания.
- **🛡 Страховка** — ОСАГО / КАСКО / свои полисы с фото и контролем срока.
- **📅 Интеграция с календарём** — события создаются только по явному действию
  через локальный Calendar Provider; никакого облачного кода.
- **💾 Импорт и бэкапы** — импорт старых CSV / MyCar, экспорт CSV по сущностям,
  полный zip-бэкап (база + вложения) и автоматический раз-в-день бэкап в
  выбранную вами папку Google Drive через системный пикер — с проверенным
  восстановлением «заменой всего» при смене телефона.
- **📊 Статистика** — расходы по годам / категориям / сервисам, километры по годам.
- **🌍 RU + EN** интерфейс; Material 3, тёмная тема, язык приложения отдельно
  от системы.

iOS-компаньон (KMP-модуль `:shared` + SwiftUI) в разработке — см.
[docs/ios-port.md](docs/ios-port.md).

## Скачать

APK берите в [**Releases**](https://github.com/hellofaduck/CarCareHelper/releases),
установите как обычно (Android один раз спросит разрешение на установку из
этого источника). Приложение умеет обновлять себя с GitHub Releases — но
только если вы включите это в Настройки → Обновление.

## Приватность

Данные машины не покидают устройство. Каждое разрешение и его причина:

| Разрешение | Зачем |
|---|---|
| `POST_NOTIFICATIONS` | Напоминания об износе расходников, сроках страховок и устаревшем пробеге. |
| `READ_CALENDAR` / `WRITE_CALENDAR` | Создание событий календаря для планового ТО — только по нажатию «В календарь». |
| `INTERNET` | Опциональный самоапдейтер: проверка и скачивание обновлений приложения с `api.github.com`. Ничего больше — никогда. |
| `REQUEST_INSTALL_PACKAGES` | Тот же апдейтер: передача скачанного APK системному установщику (каждую установку подтверждаете вы). |

Тумблер автообновления **выключен по умолчанию** — пока вы его не включите,
приложение не делает ни одного сетевого запроса. Без аналитики, телеметрии и
аккаунтов.

## Технологии

Kotlin 2.4 · Jetpack Compose (Material 3) + Navigation 3 · Room (KMP, история
схемы с v1) · WorkManager · kotlinx-datetime / serialization · KMP-модуль
`:shared`, общий с iOS-портом на SwiftUI · сборка/тесты/линты/сканы в Docker
(ktlint, detekt, Android Lint, gitleaks, osv-scanner, CycloneDX SBOM) ·
600+ unit / Robolectric / Compose UI тестов.

## Разработка

Единственное требование к хосту — Docker: всё (сборка, тесты, линты, сканы
секретов и зависимостей) выполняется в зафиксированном контейнере:

```bash
scripts/build.sh    # собрать debug APK (app/build/outputs/apk/debug/)
scripts/test.sh     # unit + Robolectric + Compose UI тесты
scripts/lint.sh     # ktlint + detekt + Android Lint
scripts/scan.sh     # gitleaks (секреты) + osv-scanner (зависимости)
scripts/check.sh    # всё сразу, fail-fast
```

Первая сборка создаёт Docker-образ (JDK 21 + Android SDK, ~10 минут), дальше
всё кэшируется. Apple Silicon работает в родных `arm64`-контейнерах; запасной
путь — `BUILDER_ARCH=amd64 scripts/build.sh`. iOS-таргеты собираются на хосте
только через `scripts/ios-*.sh` (см. [docs/ios-port.md](docs/ios-port.md) §8.3).

Хотите запустить приложение без Android Studio? `scripts/emulator.sh` поднимет
локальный эмулятор, а `scripts/install.sh` поставит туда debug APK.

Релизы управляются тегами (`scripts/release.sh bump X.Y.Z` → пуш тега → CI
подписывает APK, прикладывает SBOM и публикует GitHub Release) — см.
[docs/PUBLISHING.md](docs/PUBLISHING.md).

## Авторы

- **Вячеслав ([@hellofaduck](https://github.com/hellofaduck))** — продукт,
  тестирование и релизы.
- **GLM ([Z.ai](https://z.ai))** — ИИ-модель, написавшая кодовую базу в
  агентных сессиях вместе с владельцем.

## Участие

Issues и pull requests приветствуются. Сначала загляните в
[CONTRIBUTING.md](CONTRIBUTING.md): Docker-пайплайн гоняется на каждом PR, а
новые строки интерфейса должны попадать сразу и в `values/`, и в `values-ru/`.

## Лицензия

[Apache-2.0](LICENSE). Vendored-скиллы и их лицензии перечислены в
[.zcode/skills-upstream/README.md](.zcode/skills-upstream/README.md).
