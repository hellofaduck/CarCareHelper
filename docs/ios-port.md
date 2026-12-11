# iOS port — feasibility study

Исследование выполнено 2026-12-02. Статус: **фазы 1–3 выполнены (2026-12-07/08,
см. §7)**; следующая — фаза 4 (экраны). Зафиксированы решение, план и практики
организации репозитория.

## 1. Решение

**Вариант: KMP-ядро + нативный SwiftUI** (выбран из трёх рассмотренных
2026-12-02). Домен, БД, парсеры и логика напоминаний остаются в общем
Kotlin-модуле; весь UI — настоящий SwiftUI.

Альтернативы, отвергнутые взвешенно:

- **Чистый Swift/SwiftUI-рерайт** — максимальная «нативность» инструментария,
  но это полный форк продукта: каждая фича навсегда делается дважды (~×2),
  полная стоимость выше выбранного варианта.
- **Compose Multiplatform** — дешевле всех (UI 15,5 тыс. строк
  переиспользуется), iOS-stable с 1.8.0, но рендер Skia, а не нативный — под
  требование «максимально нативно» не попадает.

## 2. Инвентаризация (на чём строится оценка)

Single-module `:app`, ~21 600 LOC main-кода + 19 100 LOC тестов (561 `@Test`).

| Слой | LOC | Переносимость |
|---|---|---|
| `core/` (износ, напоминания, статистика, масломер, политика бэкапа) | 875 | 100% чистый Kotlin (`java.time` + coroutines) |
| `data/repository/` (11 репозиториев) | 806 | чистый (Flow) |
| `data/import/` (legacy CSV, MyCar JSON, мапперы) | 1 826 | чистый, кроме `org.json` (MyCar-парсер) |
| `data/export/` (CSV + zip) | 520 | чистый JVM (`java.util.zip`) |
| `data/db/` (Room v7: 13 сущностей, 13 DAO, 6 миграций 1→7) | 1 349 | Room-аннотации; без FTS/триггеров/конвертеров |
| `backup/`, `notifications/`, `settings/` | ~2 950 | Android-специфика; все сторы interface-first |
| `ui/` Compose (277 composable, 5 табов) | 15 495 | Android-only |

Платформенная поверхность: Compose M3 + Navigation 3, WorkManager (проверка
напоминаний раз в 12 ч), NotificationCompat (3 действия), CalendarContract,
SAF → папка Drive (перезапись-ротация одного zip), SharedPreferences (6 сторов),
AlarmManager только для рестарта после restore. **Нет**: виджетов, шорткатов,
камеры, биометрии, FTS, триггеров, DataStore. Локализация: 398 ключей + 7
plurals × RU/EN, 43 ключа с позиционным форматированием.

## 3. Почему KMP здесь дёшев

- ~5 000 LOC уже чистый Kotlin — переезжают в `commonMain` почти как есть;
- платформенные зависимости спрятаны за интерфейсами (готовые точки
  `expect/actual`);
- Room официально KMP-stable: те же сущности, DAO и миграции 1→7 работают на
  обеих платформах;
- `org.json` — единственная Android-зависимость переносимой логики, меняется
  на `kotlinx.serialization`;
- 561 JVM-тест переезжает вместе с кодом и страхует реструктуризацию.

## 4. Целевая архитектура

```
CarCareHelper/
├── shared/                      # Kotlin Multiplatform-модуль
│   └── src/
│       ├── commonMain/          # core/, data/repository, data/import,
│       │                        # data/export, data/db (Room), интерфейсы сторов
│       ├── androidMain/         # actual: SharedPreferences, Room-драйвер, zip
│       └── iosMain/             # actual: BundledSQLiteDriver, zip
├── app/                         # Android-приложение (как есть): Compose UI,
│                                # WorkManager, SAF, CalendarContract
└── ios/                         # Xcode-проект: SwiftUI-приложение
```

- Room на обеих платформах через **`BundledSQLiteDriver`** (встроенный SQLite
  одной версии) → `carcare.db` из zip-бэкапа **двоично совместим
  Android↔iOS**: бэкап с телефона разворачивается на iPhone буквально.
  Уточнение (2026-12-07, фаза 2): Android остаётся на фреймворковом SQLite —
  нулевое изменение поведения боевого приложения посреди порта;
  `BundledSQLiteDriver` — только iOS. Формат файла SQLite стабилен между
  версиями движка, двоичная совместимость бэкапов сохраняется; вернуться к
  bundled-на-обеих можно позже, если появятся признаки дрейфа.
- Kotlin-фреймворк подключается к Xcode-проекту; **SKIE** (Touchlab,
  бесплатный Gradle-плагин) даёт `Flow` → `AsyncSequence` и sealed-классы →
  Swift-enum'ы, чтобы SwiftUI-код не выглядел мостом.
- Android-приложение остаётся зелёным на каждом шаге: реструктуризация —
  перенос файлов и подмена `java.time`, без форка.

## 5. Единственный поведенческий редизайн: напоминания

Паттерн WorkManager «перепроверка каждые 12 ч» на iOS не переносится (фоновая
execution не гарантирована). Нативная замена:

- при каждом запуске/foreground и при каждом изменении данных общее ядро
  считает напоминания на **горизонт 30–60 дней**, iOS-слой идемпотентно (по
  стабильным id) расставляет `UNNotificationRequest`;
- действия «В календарь / Отложить / Скрыть» = `UNNotificationCategory`;
- `BGAppRefreshTask` — best-effort перепроверка;
- сценарий «данные меняются только через приложение» (product.md §10a) делает
  модель корректной: без изменений данных напоминания не сдвигаются.

## 6. Маппинг платформенных кусков

| Android | iOS | Примечание |
|---|---|---|
| Compose UI (15 495 LOC, 5 табов) | SwiftUI: TabView + toolbar-свитчер, sheets вместо M3-диалогов | ~12–15k LOC Swift, крупнейший кусок |
| Zip-бэкап/restore | `expect/actual ZipIO`: Android `java.util.zip`; iOS — zlib из Kotlin/Native или ZIPFoundation | формат zip не меняется |
| SAF → Drive-бэкап | UIDocumentPicker → папка iCloud Drive + security-scoped bookmark | тот же паттерн «синхронизирует система, не мы» |
| CalendarContract | EventKit `EKEventStore` (write-only) | тоже системное хранилище |
| PickVisualMedia (фото СТС/полиса) | PhotosPicker (без разрешений) | |
| SharedPreferences (6 сторов) | UserDefaults за теми же интерфейсами | тривиально |
| Restore + self-kill | закрыть БД, подменить файлы, переоткрыть | на iOS проще — `exit(0)` не нужен |
| 398 строк RU/EN + plurals | String Catalog (xcstrings), конвертация скриптом | механика |
| Vector-drawable иконки | SF Symbols | почти 1:1 |
| `geo:`/maps URL | `MKMapItem.openInMaps` | тривиально |

## 7. План фаз и трудозатраты

| Фаза | Содержание | Исполнитель | Нужен Xcode? |
|---|---|---|---|
| **1. Реструктуризация** | выделить `:shared`; `java.time`→`kotlinx-datetime` (50 файлов); `org.json`→`kotlinx.serialization`; zip за интерфейс; Android зелёный, 561 тест проходит | `flash-developer` батчи в worktrees | **нет — чистый Docker** |
| **2. Room→KMP** | BundledSQLiteDriver, таргет iosSimulatorArm64, миграционные тесты на обеих платформах | `flash-developer` | для iOS-тестов — да |
| **3. iOS-каркас** | Xcode-проект, фреймворк+SKIE, TabView-шелл, свитчер авто, тема, xcstrings, DI | основной агент (Swift) | да |
| **4. Экраны** | Таймлайн → Расходники → План → Сервисы → Настройки, итеративно по табу | `flash-developer` — Swift-экраны и доработки ядра | да |
| **5. Интеграции** | уведомления+действия, EventKit, iCloud-бэкап/restore, PhotosPicker, карты | `flash-developer` | да |
| **6. Полировка** | тесты Swift-слоя, accessibility, аудит по HIG, RU/EN-ревью | `flash-developer` | да |

**Правка 2026-12-08 (по решению):** `flash-developer` не привязан к
языку — начиная с фазы 4 весь новый код, включая Swift-экраны, пишут субагенты
`flash-developer`; основной агент проектирует контракты, сливает ветки и
держит ворота. Исполнитель фазы 3 в таблице — история «как было».

Суммарно ~60% стоимости полного Swift-рерайта; дальнейшая разработка фич —
~×1.3 (ядро одно, UI два тонких слоя) вместо ×2. Ключевая развилка: **фаза 1
не требует Xcode** и запускается в существующем Docker-конвейере в любой
момент.

**Фаза 1 выполнена (2026-12-07)** — 4 задачи `flash-developer`-агентов в
worktree'ах, слияние централизованно. `:shared` создан (KMP, таргеты
android+jvm; на AGP 9 потребовался `com.android.kotlin.multiplatform.library`
вместо `com.android.library` — связка с `kotlin-multiplatform` не настраивается);
`core/` и `data/export` в `commonMain`; `java.time`→`kotlinx-datetime 0.8.0`
(месячная арифметика сверена эмпирически против артефакта; фактическое API:
`toEpochDays(): Long`, `DateTimeUnit.MONTH`); `org.json`→
`kotlinx-serialization-json 1.13.0` (tree-navigation, семантика org.json
воспроизведена helpers); zip и `java.io.Writer` за интерфейсами `ZipSink`/
`CsvWriter` (JVM/Android actual, ios-стаб). Коммиты: `4978972` (T1), `f8e7ae5`
(T3), `03dd6e1` (T4), `0688c99` (T5); слияния `59bc3a0`/`97ec107`/`aed9040`;
центральный `check.sh` на склеенном дереве: **625/0, CHECK_EXIT=0**. Осталось
платформенным в `:app` по делу: `PartTagLocalizer` (маппит на `R.string`);
`data/db`+репозитории переносятся фазой 2 (Room-KMP).

**Фаза 2 запущена (2026-12-07)** — установлен Xcode 27.2 (лицензия
принята, iOS 27.2 SDK + симуляторы), на хост поставлен JDK 21
(Homebrew `openjdk@21`, `/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/
Contents/Home` — тот же мажор, что в Docker). Волна 1 — два
`flash-developer`-агента в worktree: **T-IOS1** (таргеты `iosArm64` +
`iosSimulatorArm64` в `:shared`; хостовый `scripts/ios-test.sh` с локом
`/tmp/cch-ios-lock`; согласованное исключение в AGENTS.md №1 — Apple-таргеты
в Docker не собираются) и **T-DB** (`data/db` → commonMain как Room-KMP;
Android без изменений поведения — см. уточнение драйвера в §4). Слияние,
центральный Docker `check.sh` + хостовый iOS-тест — за оркестратором.

**Фаза 2 выполнена (2026-12-08)** — три задачи `flash-developer`-агентов
(T-DB работал через паузу: чекпоинт → возобновление с тем же
контекстом): T-IOS1 `18fd523` (слияние `51a8297`), T-DB `80acd7c` (слияние
`ac2740d`), T-REPO `cecb251` (слияние `d775f6c`); интеграционные фиксы
оркестратора `92dc485` + `2545b43`. В `:shared` теперь: `core/`,
`data/export`, `data/db` (Room-KMP: 13 сущностей/DAO, миграции 1→8 на
`androidx.sqlite.SQLiteConnection`; `RoomDatabaseBackup` честно остался в
androidMain — iOS сделает свой checkpoint/copy у BundledSQLiteDriver),
`data/repository` (11 файлов, перенесены **без единой правки** — слой уже
был common-чистым; `Dispatchers` в нём не используется). Итоговые ворота:
центральный `check.sh` — **CHECK_EXIT=0, app 625/0 + shared jvmTest 2/0**;
хостовый `scripts/ios-test.sh` — **IOS_TEST_EXIT=0** (commonTest на
симуляторном таргете + компиляция iosArm64; `CarCareDatabase_Impl`
генерируется для всех 4 таргетов; схемы байт-идентичны).

Уроки фазы 2 (все — в `shared/build.gradle.kts` с комментариями): KSP
2.3.12 запрещает top-level `ksp(...)` в KMP — только per-target
`add("ksp<target>")`, отсутствие записи = молчаливый отказ кодегенерации;
`@ConstructedBy` + `expect object RoomDatabaseConstructor` обязателен для
не-Android таргетов; iOS-таргеты объявляются **только на macOS-хосте** — на
linux ktlint-таски iOS-сорссетов тянут создание KSP-тасок
(«Unknown host target») и ломают глобальный lint-агрегат; ktlint в KMP
линтит KSP-generated код и штатные исключения не работают — setSource
минус generated (+ чистка stale `ktLint/*_errors.bin`); глобальной `test`
-таски у KMP-модуля нет — `:shared:jvmTest` прописан в compose-сервисе явно;
первая K/N-компиляция вскрыла 2 JVM-only API в commonMain (`MutableMap.merge`,
`"%04x".format`), невидимых для таргетов jvm+android. Решение по
`withHostTest {}`: **не включаем** — commonTest исполняется на jvm (Docker) и
iosSimulatorArm64 (хост); warning остаётся как шум. Осталось платформенным в
`:app` по делу: `ui/`, notifications, backup/SAF-обвязка, сторы настроек,
`PartTagLocalizer`. **Далее — фаза 3** (Xcode-проект через xcodegen, SPM
direct, SwiftUI-шелл) — Swift-слой основного агента.

**Фаза 3 выполнена (2026-12-08)** — основной агент (Swift), старт по команде
оркестратора. Коммиты `c297a18` (каркас) + `7dcde50` (parity-гейт). Что встало
на место (практики §10 — все применены): `ios/` с декларативным
xcodegen-проектом (`project.yml` в git; `xcodeproj`/`Info.plist`/
`DerivedData` генерируются и гитигнорятся); интеграция фреймворка —
**direct integration**: pre-build script-phase гоняет
`:shared:embedAndSignAppleFrameworkForXcode` (static `Shared.framework`,
`FRAMEWORK_SEARCH_PATHS=$(BUILT_PRODUCTS_DIR)`, user-script sandboxing
выключен; уточнение к практике №2: `swiftPMDependencies` нужен только для
потребления SPM-пакетов из Kotlin — для связи Xcode↔фреймворк он не нужен);
SwiftUI-шелл — TabView из 5 табов на тех же `tab_*`-ключах, что и Android
навбар, `@Observable AppDependencies` (manual DI), `SharedProbe` — тонкий
шов над фреймворком (практика №5); deployment target **iOS 17.0**
(`@Observable`); `Version.xcconfig` генерируется `scripts/ios-build.sh` из
`versionName/versionCode` (практика №3); `Localizable.xcstrings` — 437
ключей en+ru с плюралами, генератор `scripts/gen-xcstrings.py`, паритет —
JUnit-тестом в `check.sh` (практика №4; конверсия `%1$s`→`%1$@` отложена до
фазы 4 — в шелле форматированных строк нет); обёртки `scripts/ios-build.sh`
/ `ios-check.sh` с хост-локом (практика №6); `.gitignore` под Xcode (№7).
Ворота: `ios-check.sh` — **IOS_CHECK_EXIT=0** (3 Swift Testing-теста, включая
прямой вызов `Wear.shared.overallFraction`); центральный `check.sh` —
**CHECK_EXIT=0, 626/0** (625 + parity); в симуляторе (iPhone 18 Pro, iOS
27.2) приложение запускается на EN и RU, карточка «Shared Kotlin core is
live · Overall wear demo: 42%» — ядро считает живьём. SKIE отложен до фазы
4 (Flow шелл не потребляет). Записан Robolectric-флейк ProfileScreenTest
(SQLiteConnectionPool) — не воспроизвёлся при повторе. **Далее — фаза 4**:
экраны по табу за итерацию, начиная с Таймлайна (Room на iOS через
BundledSQLiteDriver в AppDependencies + SKIE для Flow).

**Фаза 4, итерация 1 выполнена (2026-12-08)** — Таймлайн v1 на живых данных:
крест-платформенное обещание порта доказано на экране. Организация (по
решению: весь новый код — субагенты, `flash-developer` не привязан к
языку): T-CORE (flash-developer, `db448c3`) — iosMain `IosAppContainer` +
`createIosAppContainer(databasePath)` (Room + все 7 миграций +
BundledSQLiteDriver; запросы на `Dispatchers.Default` — IO на native
недоступен) и `FlowBridge` (`Flow<T>.subscribe(onEach, onError, onDone)`, все
4 аргумента обязательны; SKIE отвергнут — нет на Maven Central); T-SWIFT
(general-purpose, разовая ошибка, `43436b6`) — экран; приёмка flash-developer
(`c88e0ac`/`9b97254`/`54a327a`) — 5 реальных дефектов: кэшированный
DateFormatter игнорировал календарь/таймзону, негригорианские календари
ломали даты из epochDay, нулевые суммы дней показывали «0 ₽», подписки текли
и сбрасывали ленту при stop→start/смене авто, deinit не был isolated.
Слияние `a5426ed`. AppDependencies открывает `Documents/carcare.db` (папку
создаёт FileManager, файл — драйвер), БД закрывается в `isolated deinit`.
Мерж: операции + одиночные пробеги, день-группировка по убыванию epochDay
(tie-breaker — индекс источника: Swift `sorted` нестабилен), дедуп пробега
при операции с пробегом в тот же день, `latestOdometerKm` = max; стоимость —
литерал «N ₽» (конверсия `%1$s`→`%1$@` отложена), км —
`Measurement<UnitLength>`. Ворота: IOS_BUILD/IOS_CHECK_EXIT=0 — 19
Swift-тестов (13 мерж + 4 жизненный цикл VM + 2 шелл); центральный check.sh
CHECK_EXIT=0. На экране (iPhone 18 Pro, DeviceHub): Таймлайн открыл
Android-снятую carcare.db (v8: Volga Sigma, 32 операции, 16 пробегов) на EN
и RU — «43 730 km»/«43 730 км», группы дней с суммами («8 Apr 2026 …
6 750 ₽»), «Odometer update»/«Обновление пробега», категории; заголовки
операций остаются на языке ввода — пользовательский контент не переводится.
Отложено на итерацию 2: loading-флаг (краткий flash пустого состояния при
смене авто), локализованный баннер ошибок потока, точный Android-дедуп
`(epochDay, km)`, локаль-зависимая группировка чисел.

**Фаза 4, итерация 2 выполнена (2026-12-08)** — экран «Запчасти» v1
(read-only), весь код — один `flash-developer`-агент (Kotlin + Python +
Swift; коммиты `d43e59d`/`a9650e7`/`5c27734`, слияние `db99ebf`). (1)
`IosAppContainer` получил четвёртый репозиторий — `partRepository`
(`PartRepository(database.partDao())`). (2) Выполнена отложенная конверсия
плейсхолдеров каталога: `gen-xcstrings.py` теперь пишет `%N$s`→`%N$@`,
`%N$d`→`%N$ld` в значениях каталога (строки и плюралы; Android-источник не
меняется), parity-гейт ужесточён — вторым тестом каталог навсегда закрыт для
Android-спецификаторов; 437 ключей без изменений, 68 записей сконвертировано
(аудит: непозиционных `%s/%d` в источниках нет). (3) Экран: карточки
активных запчастей (имя; чип тега — зеркало `PartTagLocalizer`, 25 RU-тегов;
полоса износа `Wear.shared.overallFraction/threshold` — то же ядро commonMain,
что на Android; остаток км/дни<100/месяцы≥100, `parts_due_now/overdue`,
прогноз даты) + архив «Установлен → Снят» (`DisclosureGroup`,
`part_history_*`); формулы износа — дословное зеркало Android
`PartsViewModel.kt` (включая клэмпинг `plusMonths` и проекцию
`OdometerStats.projectTargetDate`); жизненный цикл подписок — по
захардкоженному паттерну итерации 1. Формы/диалоги/шины/мутации — отложено.
Ворота: LINT_EXIT=0, parity XML 2/0/0, IOS_TEST/BUILD/CHECK_EXIT=0 — 51
Swift-тест (+32: PartsLogic 28, PartsViewModel 4). Урок сборки: Docker-gradle
и host-gradle на одном дереве гонятся за кэшами (`shared/build`,
`.gradle/configuration-cache`) — гейты строго последовательно; лечение:
удалить протухшие configuration-cache/ktLint-снапшоты и перезапустить.

**Фаза 4, итерация 3 + параллельная волна выполнены (2026-12-08).** По
вопросу параллельности — волна из четырёх `flash-developer`-
агентов в изолированных worktree'ях с непересекающимися файловими
периметрами (мерджи без конфликтов; гейты агентов сериализуются на
глобальных локам `/tmp/cch-*-lock`): (1) **экран «План» v1** (`2313b13` +
`9a70791`, слияние `bd6b8be`) — read-only список PLANNED-пунктов через новый
`plannedMaintenanceRepository`; пороги — `ReminderEngine.shared.
planDueThreshold(dueEpochDay:dueKm:today:currentKm:)` («today» из Swift —
`Kotlinx_datetimeLocalDate.companion.fromEpochDays`); бейджи и строки
«к дате»/«на N км»/«осталось дней» — зеркало PlanBadges/PlanListItems;
порядок карточек — порядок DAO, как в Android; 66 Swift-тестов (+15);
проверен на экране EN+RU на шести сеяных планах (просроченный по дате,
«скоро», по км, комбинированный — сверка до дня и километра). (2)
**Полировка Таймлайна** (`5d5084a`/`70f9bb1`/`c0e26db`, слияние `e0572a6`) —
гашение flash пустого состояния при смене авто (loading-гейт по обоим
потокам), локализованный баннер ошибок потока (`timeline_error_text`/
`dismiss`, RU+EN, каталог 437→439), точный Android-дедуп `(epochDay, km)`;
56 тестов (+5). (3) **Retry-правило Robolectric-флейков** (`cef94f7`,
слияние `05c1ab8`) — после двух срабатываний за день: гигиена
ProfileScreenTest (tearDown/looper-idle) + узкое JUnit4-правило — только
`IllegalStateException` c `SQLiteConnectionPool`, никогда вместе с
`AssertionError`, максимум 1 повтор, громкий `[FLAKE-RETRY]`-лог; 9 тестов
на само правило. (4) **Фикс ktlint×KSP-генератов** (`05c38bd`, слияние
`c89d784`) — обход из 80acd7c резолвил `source.files` жадно на конфигурации
и на чистом дереве не срабатывал вовсе; заменён на `ktlint { filter {
exclude(Spec) } }` из DSL плагина (лениво, покрывает все check/format-задачи
`:shared`, ручной код остаётся под линтом); доказано красным базисом с
чистого состояния, зелёными прогонами ×3 (включая принудительное исполнение
без кэшей) и негативным контролем, поймавшим подброшенное нарушение.

**Фаза 4, итерация 4 выполнена (2026-12-09).** Экран «Сервисы» v1
(read-only, один агент `flash-developer`: `01ab616`, слияние `b689d8d`):
список СТО-пресетов в порядке DAO (`ORDER BY name ASC` — BINARY, латиница
раньше кириллицы); карточки имя/адрес/контакт; кнопка «Открыть в
Яндекс.Картах» только у пресетов с `mapsUrl` или адресом; тап по карточке —
история работ в `fullScreenCover`: операции, чей свободный текст `place`
равен имени сервиса после трима без учёта регистра (`nil`-места исключены),
newest-first со стабильным тай-брейком по индексу источника (Swift `sorted`
нестабилен, Kotlin `sortedByDescending` — стабилен). Maps-переход
адаптирован под iOS: вместо Android `geo:0,0?q=` строится
`https://maps.apple.com/?q=` через `URLComponents` (`%20`, кириллица
перцент-кодируется), открытие `UIApplication.open` с алертом
`services_no_maps_app` при неудаче. 6-й репозиторий
`servicePresetRepository`; новых строк ноль — 11 ключей `services_*` уже
были в каталоге. 86 Swift-тестов (+15: ServicesLogic 12, ServicesViewModel
3). Проверен на экране EN+RU на сеяных в демо-БД пресетах (TRS-Motors 11
работ, Колесо 2, KIBERCAR/KochCAO по 3 — сверка до километра и дня,
включая две работы одного дня по 36 786 км). **Урок ворот:** центральный
`check.sh` поймал detekt `LongParameterList` (7 параметров конструктора
`IosAppContainer`), невидимый для host-ворот iOS (компиляция фреймворка
без detekt); фикс `9a23903` (слияние `2e991f4`): конструктор свёрнут до
`database`, репозитории — property-инициализаторы (Swift-API не изменился,
супрессий в репо по-прежнему ноль, порог detekt не тронут). Практика
дальше: агентам, правящим `:shared`, — Docker `lint.sh` первым гейтом,
до host-ворот. Финал: IOS_BUILD/CHECK_EXIT=0, центральный `check.sh` —
«full pipeline green».

**Фаза 4, финальная волна выполнена (2026-12-09, «если возможно — в
параллель»): все 5 табов живые.** Два `flash-developer`-агента
параллельно в изолированных worktree с непересекающимися периметрами +
два follow-up-фикса по находкам экранной проверки. (1) **«Настройки» v1**
(`7d7c928`, слияние `2be186c`) — пятый таб: Оформление
(системная/светлая/тёмная через `@AppStorage` +
`.preferredColorScheme` в корне приложения) и Язык (system/ru/en пишет
`AppleLanguages`, при смене — алерт `settings_language_restart_hint`,
единственный новый ключ RU+EN в `strings_language.xml`, каталог
439→440; read-back выбранного языка). Осознанно отложено: тумблеры
таймлайна (пересекали файлы соседнего агента) и бэкап/импорт
(`BackupManager` и парсеры — Android-сторона; iOS нужны свой
checkpoint/copy и файловые пикеры). (2) **Группировка чисел по локали
приложения** (`96ff3e1`, слияние `9124810`) — `AppNumberLocale`: локаль
ТОЛЬКО из языка приложения, без региона — на Apple ICU разделитель
групп берётся из региона, если он есть (`en_RU` → «43 730»), так что
перенос региона сохранял бы баг; параметр `locale` с дефолтом во всех
числовых форматтерах (км/₽/`groupedNumber`), call-сайты не менялись;
EN → «43,730 km» / «6,750 ₽» на RU-регионе — проверено на экране.
(3) **Follow-up** (`1053373`, слияние `0456aca`) — read-back ВНЕШНЕГО
override языка (iOS «Настройки → Язык приложения»): чистая функция
`LanguageChoice.resolving(appDomain/effective/global)` — домен
приложения сильнейший сигнал; иначе effective vs global (глобальный
список — `CFPreferencesCopyAppValue`; `persistentDomain(
".GlobalPreferences")` в процессе — nil); совпало = системный язык,
различилось = внешний override. Плюс локаль карточки пробега. (4)
**Follow-up-2** (`1a089b0`, слияние `02ffdc1`): `Text(Measurement,
format:)` ИГНОРИРУЕТ `.locale()` стиля (решает окружение) — карточка
пробега переведена на общий `TimelineFormatters.kilometers` (как строки
ленты). Экранно доказано: тёмная тема мгновенно, смена языка + алерт +
перезапуск, EN-числа везде включая карточку, внешний `["ru"]` → RU-хром
и «Русский» в пикере. Приоритет plist'ов на симуляторе: домен приложения
сильнее внешней записи `defaults write`. Тесты: 86 → 105 (NumberFormatting
5, SettingsLogic 14). Ворота: host IOS_CHECK=0 (105/10), центральный
`check.sh` green ×2 (`2be186c`, `02ffdc1`).

**Волна мутаций выполнена (2026-12-09, «максимально параллельно», main
`63a2a41`)** — пять `flash-developer`-агентов одновременно, зоны без
пересечений, никто не тронул `IosAppContainer`/каталог/строки: (1)
**тумблеры таймлайна + FilterBar** (`b2c341f`, слияние `9eb7817`) — секция
«Таймлайн» в настройках (одометр вкл/фильтры выкл по умолчанию, `@AppStorage`),
FilterBar = два пикера «Год»×«Тип работ» поверх СЛИТОЙ ленты (UTC-границы
лет), raw-выбор отдельно от coerced (устаревший молча = «Все»); выбор не
персистится — как у Android (VM-стейт). (2) **форма СТО** (`017f1b9`,
слияние `f02da83`) — CRUD пресетов, FAB/карандаш/удаление с подтверждением.
(3) **форма запчастей + действия** (`00b4aa2`, слияние `0910883`) —
создание/редактирование, «Сбросить износ»/«Снять» (REMOVED со штампом
дня/км), удаление архивных; меню 25 тегов поверх свободного поля.
(4) **мутации плана + секция CANCELLED** (`26e4dae`, слияние `cc86987`) —
форма, «Готово» (±replan с горизонтной математикой PlanReplan), «Отмена»,
swipe-удаление; скрытая секция отменённых (новый DAO-запрос
`observeCancelledForVehicle`, схема v8 нетронута). У Android секции
отменённых НЕТ (cancel = строка уходит из таба) — iOS-секция это осознанное
расширение по бэклогу; заголовок переиспользует `plan_hidden_*`
(«Скрытые напоминания») — отдельный ключ `plan_cancelled_title` в бэклоге.
(5) **порт пайплайна импорта в commonMain** (`6a157e5`, слияние `05c67a0`;
фикс `a3cf9dd`, слияние `5ad3197`) — 10 файлов/1915 строк, 8 K/N-фиксов
(`java.time`→kotlinx-datetime c критичным `Padding.NONE` — `hour()/day()`
с ZERO молча роняли строки с «9:07»; InputStream→ByteArray; Math.round;
String.format→replace; putIfAbsent→getOrPut — ПОЙМАН host-воротом: Docker
не компилирует K/N); тесты переехали в commonTest (78, фикстуры — inline
константы, у K/N нет classloader). Экранизация RU+EN: полный цикл Plan
(создание→отмена→скрытая секция→swipe-удаление) со сверкой БД на каждом
шаге; фильтр «Год=2024» режет ленту корректно; формы СТО/запчастей
рендерятся и заполняются. **Ловушка verbatim-Text:** `Text(stringVar)` и
`Text(тернарник литералов)` выводятся в `String` → сырые ключи вместо
переводов (поймано на экране в заголовке формы запчасти) — фикс `d5c2900`
(слияние `63a2a41`): `titleKey: LocalizedStringKey` + `.navigationTitle(
key)`, ошибки валидации через `Text(LocalizedStringKey(key))`; типоуровневые
регресс-тесты (откат к String ломает сборку). **Урок stale-build:** зелёный
BUILD SUCCEEDED ещё не значит свежий продукт — инкрементальный бандл
не включил перекомпилированный файл, «фикс не виден на экране» лечится
сносом `DerivedData/Build/Products` и чистой пересборкой (потрачено ~40
минут дебага кода, который был правильный). Тесты: 105 → 156/14 сюит
(+15 filtering, +5 services-form, +13 parts-form, +16 plan-form, +2
titleKey). Ворота: центральный `check.sh` green ×2 (`5ad3197`, `63a2a41`),
host IOS_CHECK=0 (156/14). Оставшийся бэклог: страховка+oil (зона Plan),
Profile/VehicleStats-экраны, шины, бэкап/экспорт (checkpoint/copy +
fileExporter), iOS-импорт-UI (парсеры уже в :shared), EventKit-календарь,
`plan_cancelled_title`, релизная подготовка.

**Волна функциональных экранов выполнена (2026-12-10, «продолжай дальше
максимально параллельно», main `dd36f7f` + доки).** Сериальный прекурсор
T-REPOS (`1b74b53`, слияние `a96d9d9`) закрыл единственный конфликтный
файл волны: контейнер отдаёт `insurance`/`oil`/`tireSet`-репозитории
(конструкторы сверены: у TireSet два DAO, у Oil — DAO-валы). Далее 4
параллельных агента с непересекающимися зонами: (1) **страховка +
oil-предложение** (`4b2599b`, слияние `ebc5692`) — секция страховок с
CRUD-формой (демо-КАСКО «до 1 окт. 2025 г.» с «Просрочено» — сверка с БД
до дня) + карточка «Пора менять масло» («Срок до …», «+ План»/«Скрыть»/
«Отложить до...»); dismissal-семантика перенесена дословно (окно
`dueDay|dueKm`, snooze-день сильнее смены окна, перезапуск после
создания плана); км-интервал НЕ входит в оценку — как в Android VM
(предложения ведомы днями). (2) **статистика + профиль авто**
(`6ed76e4`, слияние `dd36f7f`) — вход двумя иконками из шапки Таймлайна
(📊 fullScreenCover статистики, ✏️ лист формы); статистика — Swift-fold
построчно по Android (total=1 457 020 ₽, км-лог 27 844, по годам
46 750/508 729/901 541, топ-категории/топ-места — сверка до рубля);
отложено: oil-checks CRUD, вложения, danger-zone. (3) **импорт CSV/MyCar**
(`294ec81`, слияние `3eb35ac`) — секция «Данные» с одной кнопкой
«Импорт данных»: fileImporter → сниффинг формата по первому символу →
общие импортёры из `:shared` (`LegacyImporter`/`MyCarImporter`
конструируются прямо из репозиториев); таргетинг — первое авто (у iOS
нет общего стора выбора — дивергенция задокументирована в VM);
Data→KotlinByteArray поштучно (мостовый факт). (4) **Replacement-флоу**
(`1d2b1b6`, слияние `1663b4d`) — после «Снять» лист «Установить деталь
на замену?» («Пропустить»/«Установить»), предзаполнение по
`asReplacementInstalledAt` (переносятся имя/тег/интервалы, точка
установки = штамп снятия) — доказано на экране vision-агентом.
Тесты: 156 → **221/20 сюит** (+5 replacement, +20 импорт, +23
страховка/oil, +17 профиль). Ворота: host IOS_CHECK=0, центральный
`check.sh` green. **Операционное:** анализатор картинок (обе модели)
утром 10.12 лёг (400 на любой формат) — скриншоты читал
`flash-developer`-агент через Read (vision-обход, рецепт в память);
параллельная сессия тем временем закрыла пункт
`plan_cancelled_title` (Android-ключ + каталог + iOS-заголовок,
`9a23f94`/`36cd852`). Оставшийся бэклог: шины, oil-checks CRUD,
вложения, бэкап/экспорт (checkpoint/copy + fileExporter), EventKit,
общий стор выбора авто (импорт таргетит первое), релизная подготовка.

**Волна 8 выполнена (2026-12-10, «продолжай дальше по плану», main
`bc21590`).** 4 параллельных агента с непересекающимися зонами от
`09b7893`, слияния по мере отчётов, конфликтов ноль. (1) **Шины**
(`2b33dfc`, слияние `850fcd5`) — секция «Резина» в Запчастях:
карточки/форма/установка/хранение/списание; `TireSetLogic` — чистый
порт `TireMileage` (сумма завершённых+открытого циклов, установки
раньше снятий в один день, span-фолбэк с деривацией конца цикла от
установки следующего комплекта для legacy-строк, clamp ≥0);
`installTireSet` повторяет штампы Android (старые комплекты →
AWAITING/RETIRED со штампом смены, у цели чистятся прежние снятия,
`recordInstall`, операция TIRE_SERVICE, одометр только при отличии от
последнего); списанные — «свежее сверху», без штампа — в конец;
локальное имя `TireSetHistoryPoint` — Kotlin `TireHistoryPoint` тоже
виден в Swift, в файлах с обоими импортами возникает неоднозначность.
~2000 строк, 23 теста. (2) **Oil-контроль + danger zone** (`0e5177e`,
слияние `b8ab122`) — секция замеров в ЭКРАНЕ СТАТИСТИКИ (размещение
как в Android: VehicleStatsScreen, не форма профиля), диалог записи,
интервалы Выкл/7/14/30/60 + км-поле только при включённых днях,
бэкфилл одометра `latest == null || km > latest.km`; красное «Удалить
авто» внизу формы с каскадом FK (включая oil_checks и oil_reminder) и
переподбором первого авто Таймлайном; СТС-вложения остаются
отложенными. +16 тестов. (3) **Экспорт БД** (`845c646`, слияние
`f98e4d8`) — v1 = сырой `carcare.db`: close → stage-копия
(`tmp/cch-backup-export/carcare-ГГГГ-ММ-ДД.db` + `-wal`/`-shm`
сиблинги, если остались) → `rebuildAfterClose` ВСЕГДА, и на пути
отказа (закрытый контейнер не остаётся установленным); свап-шов в
`AppDependencies` (хранимый `databaseURL`, observable `successor`,
identity-Hashable только для двух точек сравнения, `isDatabaseClosed`-
guard в `deinit`), `CarCareHelperApp.onChange` ставит successor в
`@State`; безопасность подписок: вкладки останавливаются
`onDisappear { stop() }` (TabView сносит офф-скрин контент),
`ImportSection` пере-идентифицируется `.id(dependencies)`; fileExporter
с `FileDocument` типа `.data`; только существующие ключи
(`backup_hint_not_configured` намеренно скрыт — текст про Google Drive
вводил бы в заблуждение). +8 тестов. (4) **Календарь** (`c6111a7`,
слияние `e0ee7d5`) — «В календарь» на плане с датой: EventKit
write-only запрос → системный `EKEventEditViewController` (аналог
ACTION_INSERT — приложение никогда не пишет молча); заголовок =
название плана, событие на весь день (END = +1 день), заметки =
пресет → контакт → адрес → работы → «истечёт на N км» → заметки
(порядок PlanDialogs.kt:300-322, пустые строки отбрасываются); отказ/
нет календаря по умолчанию/нет хоста → алерт `plan_no_calendar_app`
(ноль новых строк каталога); weak `editViewDelegate` закреплён
associated-object-релеем на время жизни редактора, nonisolated-делегат
с `MainActor.assumeIsolated`; НОВЫЙ `InfoPlist.xcstrings` (en+ru,
вне Android-пайплайна паритета) + `NSCalendarsWriteOnlyAccessUsageDescription`
в project.yml. +7 тестов. Добивка **T-QUOTES** (`7a57cd2`, слияние
`bc21590`, дефект найден при приёмке волны): Android оборачивает
`oil_delta_ml`/`oil_hint_km` в обрамляющие кавычки (защита ведущего
пробела, aapt вырезает пару при сборке) — генератор таскал их в
каталог литералами, iOS рисовал бы `" (150 мл)"`. Фикс:
`strip_enclosing_quotes()` в `gen-xcstrings.py` (правило aapt, для
строк и плюралов), паритет-тест поднят до сравнения ЗНАЧЕНИЙ
(`normalize = iosSpecifiers(stripEnclosingQuotes(raw))` в порядке
пайплайна генератора) — заодно найден латентный баг: плюралы никогда
реально не проверялись (stringUnit не разворачивался, значения были
пустышками); +2 Docker-теста. Тесты: 221 → **280/26 сюит**; ворота:
host IOS_CHECK=0, центральный `check.sh` green. **Экраном (все четыре,
на реальном Android-пулле):** переобувка шин —
штампы в БД точны до дня/км, пробеги 18 200/7 030/2 000 км сошлись с
ручным пересчётом по событиям, «Смена резины» в таймлайне,
одометр не задублирован; замер 60% → «−40% (400 мл) за 383 дня» БЕЗ
кавычек (фикс живой), интервал 7 дн / 10 000 км; экспорт
`carcare-2026-12-10.db` — integrity_check ok, внутри вся сессия,
приложение пережило свап контейнера; «Замена антифриза» в календаре
симулятора — all-day 2026-11-28→29, заметки пусты корректно (у плана
нет пресета/км/примечаний). **Операционное:** `simctl install`
МИГРИРУЕТ data-контейнер в новый UUID (демо-БД выжила, а «свежая
пустая база» — неверное допущение: всегда пере-искать `carcare.db`
перед сидом — досеянный дубль пришлось откатывать по createdAt);
`analyze_image` требует REMOTE-URL (Read грузит PNG на CDN) — локальный
`file://` даёт 400. Бэклог: zip-паритет бэкапа + restore (нужен K/N
zip-writer, JvmZipSink JVM-only), вложения/СТС (attachmentRepo не
экспонирован), общий стор выбора авто, релисная подготовка
(app-store-review скилл).

**Волна 9 выполнена (2026-12-10, «продолжай дальше по плану», main после
picker-width).** Рекогносцировка (Explore-агент) → серийный прекурсор
T-SEAM (`9c349ca`, attachmentRepository — 10-й репозиторий, +4 строки,
паттерн a96d9d9) → 3 параллельных с непересекающимися зонами → 4 добивки
по находкам; всего 8 слияний, ноль конфликтов. (1) **Общий стор
выбора** (`ceb1127`): Swift-side `VehicleSelectionStore` (@Observable +
UserDefaults `selected_vehicle_id`, НЕ :shared — iOS-адаптация Android
VehicleSelectionStore; независим от AppDependencies → переживает
backup/restore-свап контейнера; лечение stale-id пишет результат обратно
— вкладки сходятся; импорт таргетит выбранное; обязательный параметр
`selection:` отрасли на 25 тест-сайтов через `SelectionStoreFixtures.
ephemeral()`). (2) **СТС/вложения** (`4051fb1`): AttachmentStore с
конвенцией `attachments/<prefix>-<millis>.<ext>` относительно Documents
(закреплена в брифах T-ATTACH и T-ZIP одинаково), PhotosPicker без
разрешений, второе фото стороны ДОБАВЛЯЕТ строку (семантика Android
attachStsPhoto), каскад удаления авто проходит по файлам+строкам трёх
owner-типов. (3) **Zip-паритет + restore** (`9e7630c`): `IosZipSink`/
`IosZipReader` на `platform.zlib` (raw-deflate windowBits=-15, рукописные
local headers/central dir/EOCD, UTF-флаг бит 11; python3-zipfile интероп
поймал НАСТОЯЩИЙ баг писателя до слияния — cdSize +12 байт), экспорт =
манифест + 12 CSV + чекпойнт БД + вложения (v1 «голый .db» заменён),
restore = пролитие → валидация (6 причин) → стейджинг → деструктивное
подтверждение → closeDatabase → вложения → подмена файла БД последней →
rebuildAfterClose — БЕЗ рестарта (successor-свап = iOS-аналог
RestoreRestarter). (4) **Честная строка успеха** (`d394e3e`):
`backup_restore_result_success` («Данные восстановлены.»), каталог 442.
**Добивки по находкам на экране:** (5) создания авто ВООБЩЕ НЕ
БЫЛО в порте — `eb650f1`: плюс в шапке (никогда не disabled —
garage-scoped, как Android), create-режим формы профиля, новый
`TimelineViewModel.selectCreatedVehicle` (гонка insert-vs-Room-эмиссия:
selectVehicle с contains-guard отверг бы свежий id). (6) «+ открывал 3
окна поочерёдно» — List-row footgun: несколько кнопок дефолтного стиля в
одной строке List срабатывают все разом + 3 presentation-модификатора на
одном view; фикс `23a9910` = `.buttonStyle(.borderless)` (+ своп нашёл
тот же баг в Сервисах: «Открыть в картах» заодно открывал редактор).
(7) вложения не смотрелись — QuickLook `QLPreviewController` в
UINavigationController со своим Done (`9f0be2a`; голый embed без
кнопки закрытия); Android тоже без просмотра (AttachmentThumb статичен) —
продуктовый пробел обеих платформ, Android-просмотрщик в бэклоге.
(8) поле названия машины сжато по контенту — пикер растянут на всю
строку до 📊 (вся ведущая зона = tap-цель переключателя). Тесты 280 →
**330/33**; центральный `check.sh` зелёный. **Экраном подтверждено:**
создание «Тест» → автовыбор (UserDefaults=4) → рестарт
запомнил → удаление → самолечение выбора (=1, данные целы);
zip = 16 записей формат-в-формат (внешний python3 testzip=None, БД
integrity ok, СТС-фото внутри); восстановление без рестарта; просмотр
СТС; кнопки раздельные. **Операционное:** 5-часовая квота субагентов
рванула волну пополам (~17:46–18:50) — работа продолжена resume тех же
агентов (контекст и worktree-состояния целы; недоделанный T-VIEW-ATTACH
возобновился с полусобранной проводки); xcodebuild test агентов
переустанавливает приложение на общем симуляторе — ручное тестирование
промежуточных сборок (ожидаемо и даже полезно). **Уроки:** перед тем как
писать пункт в чек-лист — проверить, что аффорданс вообще
есть в коде (кнопки «+» не существовало); List-row multi-button =
обязательный borderless; квота = жёсткий ресурс волны, задачи должны
чекпоинтиться. Бэклог: страховочные вложения (InsuranceForm),
Android-просмотр вложений, релисная подготовка (решения:
иконка, App Store против sideload).

**Мини-волна после 9-й выполнена (2026-12-10, решения:
иконка — «Сгенерировать простую», дистрибуция — «Пока отложить»; main
`98c4f29`).** Два параллельных агента с непересекающимися зонами, ноль
конфликтов, слияния с первого захода. (1) **Иконка** (`63a106a`):
`scripts/gen-app-icon.swift` — AppKit SF Symbol `wrench.and.screwdriver`
белый на сплошном Petrol40 `#00697B` (светлая тема Android `Color.kt` —
тот же бренд, которым iOS тонирует карточки), 1024×1024 БЕЗ альфы,
полный bleed (углы скругляет система). Нюансы реализации в комментариях
скрипта: `NSGraphicsContext(bitmapImageRep:)` возвращает nil для реп без
альфы → рисование на обычной 4-канальной репе + flatten через
CGContext `noneSkipLast`; SF Symbol рисует ink ~82% от point size →
константа 0.70 калибрована пиксель-сканом под ink ≈57,5% холста.
Каталог `Assets.xcassets` single-size (Xcode 14+, одна universal-запись
1024) + `ASSETCATALOG_COMPILER_APPICON_NAME` в project.yml; в собранном
бандле `Assets.car` содержит `AppIcon`, `CFBundleIconName` прописан —
иконка видна на домашнем экране симулятора (подтверждено скрином).
(2) **Вложения страховок** (`98c4f29`): документы-секция в
InsuranceFormView только в режиме редактирования (новая политика —
подсказка `insurance_save_first`, как Android); маршруты
PhotosPicker(.images) + fileImporter(.pdf), ≤4 миниатюры 72pt, тап →
QuickLook AttachmentViewer (iOS-first улучшение; в Android тумбы
статичны). Архитектурно: ephemeral sheet-scoped `PlanViewModel` из
`@Environment` (никогда не `start()` — таб-потоки не задеты),
`observeInsuranceAttachments` per-open-id (аналог Android
flatMapLatest, FlowBridge all-4-args, отмена в stop/deinit), префикс
`insurance-<id>` по конвенции AttachmentStore; zone-local
`InsuranceAttachmentThumb` поверх общего `AttachmentThumbs` 512px
ImageIO-пайплайна (профильная вью приватна в своей зоне). УЛУЧШЕНИЕ над
Android в `deleteInsurance`: строки читаются ДО удаления, файлы
удаляются вместе со строками (Android оставляет файлы-сироты) —
закомментировано в коде + тест. Ноль новых строк: все 4 ключа уже были
в каталоге. **Проверка:** host ios-check 334/34 (+4 теста +1 сюита
`PlanInsuranceAttachmentTests`: запись файл+строка с нужным префиксом и
INSURANCE-owner; nil-data деградация; наблюдение только открытого
полиса с очисткой; удаление строк+файлов+полиса), центральный check.sh
зелёный; на устройстве: создание ОСАГО → строка id=3;
прикрепление фото → файл 4,1 МБ `insurance-3-<millis>.jpg` + строка
INSURANCE/3 `image/jpeg` (mime-маршрут PhotosPicker идентичен
проверенному СТС-потоку); удаление полиса → 0 строк / 0 файлов — каскад
до файлов подтверждён на устройстве. PDF-маршрут на устройстве не
упражнялся (файла под рукой не было) — покрыт юнит-тестами деградации.
Бэклог: Android-просмотр вложений, релисная подготовка (отложена).

## 8. Риски и оговорки

1. **Реструктуризация (фаза 1) — самая рискованная часть**: `java.time` →
   `kotlinx-datetime` в 50 файлах таит нюансы арифметики месяцев/периодов.
   Митигация: 561 тест, пофайловое прохождение.
2. **Room-KMP моложе Android-Room** — но наш профиль (без FTS/конвертеров/
   сырых SQL-трюков) в зоне зрелого ядра.
3. **Правило «всё в Docker» ослабляется**: iOS-часть собирается только
   `xcodebuild` на хосте. Компромисс: обёртки `scripts/ios-*.sh`; Docker
   остаётся для всего Gradle/Kotlin.
4. **Весь новый код — субагенты `flash-developer`** (агент не привязан к
   языку: Kotlin и Swift; решение с фазы 4) — основной агент
   проектирует контракты, сливает и держит ворота. Фаза 4 — главный
   последовательный (не параллельный) участок.
5. **Подпись на своём устройстве** бесплатна (Apple ID, профили живут
   7 дней); App Store и аккаунт разработчика ($99/год) не нужны, пока не
   решено публиковаться.
6. **Счётчик версий БД продолжается в `:shared`** (текущая v7); iOS стартует
   сразу с v7 — отдельной миграционной истории новой платформы нет, restore
   поднимает любой бэкап v≤7.

## 9. Следующие шаги (переход к практике)

1. **Начать без Xcode** → фаза 1 целиком в Docker-конвейере силами
   `flash-developer`-агентов; Xcode понадобится только на фазах 2–3.
2. **Сначала увидеть на экране** → установить Xcode, фазы 1→3 компактно
   подряд, показать каркас с одним экраном в Simulator.

Ограничение для обоих путей: iOS SDK не собирается в Docker — Xcode на хосте
неизбежен начиная с фазы 2; на момент исследования установлен только
CommandLineTools (Swift 6.4, без `xcodebuild`/simctl).

## 10. Организация репозитория

Решение (2026-12-07): **монорепо** — конфигурация, рекомендуемая JetBrains для
KMP и принятая в production (kotlinconf-app, Workday, STRV). Multi-repo с
публикацией артефактов отвергнут: он осмыслен для brownfield и разделённых
платформенных команд, а его релизные церемонии несовместимы с темпом батчей;
git submodules — анти-паттерн для KMP.

Структура — §4 (`app/` + `shared/` + `ios/`), Room и схема БД в `shared`:
главный выигрыш монорепо — миграция БД + оба UI одним атомарным коммитом
(схема менялась 7 версий за первый месяц проекта).

Практики, применяемые при старте фазы 3:

| # | Практика | Зачем |
|---|---|---|
| 1 | Xcode-проект декларативно через **xcodegen**: `project.yml` в git, `*.xcodeproj` генерируется | рукописный `pbxproj` + параллельные агенты = немерджимые конфликты; маленький yml мерджится легко (Tuist избыточен для нашего размера) |
| 2 | Интеграция Kotlin→iOS через **SPM direct integration** (не CocoaPods) | официальный путь Kotlin 2.x (`swiftPMDependencies`) |
| 3 | **Версия в одном месте**: `versionName` в Gradle → генерация `Version.xcconfig` для xcodegen | два ручных счётчика версий разъедутся за месяц |
| 4 | **Паритет строк — тестом**: JUnit-тест в `check.sh` сравнивает наборы ключей `strings.xml` ↔ `xcstrings` (+ plurals) | ловит дрейф RU/EN между платформами; расширение правила AGENTS.md №3 на вторую ОС |
| 5 | `shared` потребляется iOS **одним входом** (один фреймворк, umbrella-паттерн Workday) | меньше склейки; одна предсказуемая точка входа для всех субагентов |
| 6 | **Симметричные обёртки**: `scripts/ios-build.sh` / `ios-check.sh` (host, xcodebuild) + host-лок на iOS-сборки между агентами, отдельные `DerivedData` на worktree | прямая аналогия Docker-лока `/tmp/cch-build-lock`; параллельность агентов сохраняется |
| 7 | **`.gitignore` под Xcode до первого коммита** `ios/`: `xcuserdata/`, `DerivedData/`, `*.xcuserstate`, `.DS_Store` | не тонуть в мусоре с первого дня |

Не делать: выносить `shared` в отдельный репо «ради чистоты»; git submodules;
коммитить сгенерированное (`pbxproj`, DerivedData).

## 11. Инструментарий

- **13 скилов для порта установлены** в `.zcode/skills/` 2026-12-07 (перечень —
  AGENTS.md; источники, лицензии и аудиты — коммит `dd7737c`): SwiftUI ×2,
  Swift-стиль, Swift Testing, перф-аудит, автоматизация Simulator, xcode-build,
  App Store review, KMP ×4 (включая два официальных JetBrains `Kotlin/*`).
- **Apple Agent Skills экспортированы нативно (2026-12-07)**:
  `xcrun agent skills export` из установленного Xcode 27.2 — 11 скилов
  (`swiftui-specialist`, `swiftui-whats-new-27`, `app-intents-specialist`,
  `app-intents-whats-new-27`, `building-document-based-swiftui-applications`,
  `app-resizability`, `adopt-c-bounds-safety`,
  `audit-xcode-security-settings`, `device-interaction`, `modernize-tests`,
  `xctrace`) установлены на пользовательский уровень `~/.agents/skills/` —
  НАМЕРЕННО вне репо: контент Apple лицензируется для локального
  использования, а репо публичное. Комьюнити-зеркала по-прежнему не
  использовать.

## Источники

- [JetBrains: Compose Multiplatform 1.8.0 — iOS stable](https://blog.jetbrains.com/kotlin/2025/05/compose-multiplatform-1-8-0-released-compose-multiplatform-for-ios-is-stable-and-production-ready)
- [Kotlin: supported platforms](https://kotlinlang.org/docs/multiplatform/supported-platforms.html)
- [Android Developers: Room для KMP](https://developer.android.com/kotlin/multiplatform/room)
- [Room vs SQLDelight в 2026](https://docs.bswen.com/blog/2026-03-14-room-vs-sqldelight-kmp)
- [JetBrains: конфигурации KMP-проекта (монорепо)](https://kotlinlang.org/docs/multiplatform/multiplatform-project-configuration.html)
