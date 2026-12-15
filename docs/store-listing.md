# App Store listing — CarCareHelper (черновик для вставки в App Store Connect)

Status: DRAFT (2026-12-15). Решения и ограничения — приватный план релиза
(локальный `docs-private/`, в репозиторий не входит); страницы
поддержки/политики — `website/` (GitHub Pages `hellofaduck.github.io/CarCareHelper`).

## Запись приложения (New App в App Store Connect)

| Поле | Значение | Примечание |
|------|----------|------------|
| Платформа | iOS | |
| Имя | `CarCareHelper` | ≤30 ✓; уникальность во всём App Store проверится при создании — занятое имя придётся менять (имя можно править до выпуска) |
| Primary language | **рекомендация: English** | ⚠️ После создания записи НЕ меняется. RU добавляется локализацией и показывается русским пользователям; EN-первичность охватывает «весь мир без ЕС» |
| Bundle ID | `com.carcarehelper.app` | из списка идентификаторов команды подписи (см. приватный план) |
| SKU | задаётся при создании записи | внутренняя строка, наружу не показывается (значение — в приватном плане) |
| User access | Full Access | |

## Карточка (RU-локализация)

- **Название**: CarCareHelper
- **Подзаголовок** (≤30): Обслуживание авто без облака
- **Промо-текст** (≤170, опционально): Вся история обслуживания вашей машины
  — работы, пробег, запчасти и напоминания — только на вашем устройстве.
  Без аккаунтов, без облака, без слежки.
- **Описание** (≤4000):

  CarCareHelper — локальный журнал обслуживания автомобиля. Все данные
  хранятся только на вашем устройстве: никаких аккаунтов, облака, рекламы и
  аналитики.

  ЧТО ЕСТЬ

  • Таймлайн — история работ и изменений пробега по каждой машине
  • Запчасти — отслеживание износа по пробегу и времени: фильтры, масло,
    колодки, шины; архив снятых деталей
  • Шинокомплекты — установка и ротация комплектов с историей пробега
  • Планы и напоминания — плановое ТО с порогами «осталось км/дней»,
    уведомления в срок
  • Расход масла — журнал проверок уровня с динамикой
  • Страховки — полисы с датами окончания и просрочкой
  • СТО — контакты и история посещений, ссылка на карту
  • Вложения — фото и PDF (СТС, полисы, чеки) с просмотром в приложении
  • Резервная копия — zip с базой и вложениями, восстановление на месте
  • Несколько машин, тёмная тема, русский и английский

  КАК УСТРОЕНА ПРИВАТНОСТЬ

  Приложение не содержит сетевого кода: данные никуда не отправляются —
  ни нам, ни третьим лицам. Разрешения запрашиваются только в момент
  использования: уведомления — для напоминаний, календарь — когда вы сами
  нажимаете «В календарь».

  CarCareHelper не заменяет сервисную книжку, но помнит всё, что вы в него
  записали, — и не забывает это никому рассказывать.

- **Ключевые слова** (≤100, без пробелов, не из названия):
  `авто,машина,то,сервис,ремонт,пробег,масло,шины,запчасти,напоминания,журнал,гараж`
- **Поддержка**: https://hellofaduck.github.io/CarCareHelper/support.html
- **Политика конфиденциальности**:
  https://hellofaduck.github.io/CarCareHelper/privacy.html
- **Маркетинговый URL** (опц.): https://github.com/hellofaduck/CarCareHelper

## Карточка (EN-локализация, primary)

- **Name**: CarCareHelper
- **Subtitle** (≤30): Private car maintenance log
- **Promotional text** (≤170): Your car’s full service history — jobs,
  mileage, parts and reminders — stays on your device. No accounts, no
  cloud, no tracking.
- **Description** (≤4000):

  CarCareHelper is a local-only car maintenance journal. Everything is
  stored on your device: no accounts, no cloud, no ads, no analytics.

  WHAT YOU GET

  • Timeline — service history and mileage changes per vehicle
  • Parts — wear tracking by mileage and time: filters, oil, brake pads,
    tires; archive of removed parts
  • Tire sets — install and rotate sets with mileage history
  • Plans & reminders — scheduled maintenance with “km/days left”
    thresholds and timely notifications
  • Oil consumption — level check log with trends
  • Insurance — policies with end dates and expiry alerts
  • Service shops — contacts and visit history, map link
  • Attachments — photos and PDFs (registration, policies, receipts) with
    in-app viewing
  • Backup — a zip with the database and attachments, restored in place
  • Multiple vehicles, dark theme, English and Russian

  PRIVACY BY DESIGN

  The app contains no networking code: your data is never sent anywhere —
  not to us, not to third parties. Permissions are requested only when
  used: notifications for reminders, calendar — only when you tap
  “Add to calendar”.

- **Keywords** (≤100):
  `car,maintenance,service,log,mileage,oil,tires,parts,reminder,garage,offline,tracker`
- **Support / Privacy policy URL**: same as RU.

## Общие поля карточки

| Поле | Значение |
|------|----------|
| Категория (primary) | Утилиты / Utilities |
| Категория (secondary) | Лайфстайл / Lifestyle |
| Copyright | `2026 NUMA SpA` |
| Возрастной рейтинг | ожидаемо **4+**: нет веб-браузинга, нет UGC/чатов, нет покупок, нет рекламы; ссылки на карты — внешние |
| App Privacy (этикетка) | Data Not Collected — совпадает с политикой и `PrivacyInfo.xcprivacy` |

## Версия и What's New (первый выпуск)

- Рекомендуемая версия первого релиза — **1.0.0** (решение о бампе
  0.3.1 → 1.0.0 на обеих платформах в момент сабмита; `versionCode` станет
  10000, тег `v1.0.0` по конвенциям PUBLISHING.md).
- What's New (первый выпуск):
  - RU: «Первый выпуск CarCareHelper».
  - EN: “Initial release of CarCareHelper”.

## App Review Information

- **Контакт**: имя/телефон/почта — заполняет владелец при сабмите (можно
  разработчик).
- **Тестовый аккаунт**: не нужен — входа и аккаунтов нет; указать в заметках
  «No account required».
- **Заметки** (черновик, положить RU+EN):

  > This app is a fully local car-maintenance tracker. There is no login,
  > no account and no networking: all data stays on the device. To review
  > the main features: create a vehicle (「+」 in the header), add an
  > operation with mileage on the Timeline tab, check the Parts tab for wear
  > cards, add a plan on the Plan tab (a calendar event is created only when
  > the user taps “Add to calendar” — write-only permission is requested at
  > that moment), attach a photo or PDF from the vehicle profile. A backup
  > zip can be created and restored in Settings → Data. Notifications
  > permission is requested only when reminders are enabled. Screens and
  > data shown on the screenshots are demo entries.

  > (RU-вариант: приложение — полностью локальный трекер обслуживания
  > авто; входа и сети нет, все данные на устройстве; для проверки создайте
  > машину кнопкой «+» в шапке, добавьте работу на вкладке «Таймлайн»,
  > посмотрите износ на вкладке «Запчасти», план — на вкладке «План»
  > (событие в календарь создаётся только по кнопке «В календарь»),
  > вложение — из профиля машины; копия — Настройки → Данные.)

## Скриншоты (снять перед сабмитом)

- Обязателен набор **6,9″** (1320×2868 или 1290×2796), 3–10 на язык
  (RU и EN): Таймлайн, Запчасти (карточки износа), План (напоминания),
  Страховка/Профиль, Настройки — с демо-данными, с той же сборки, что
  отправляется.
- iPad-скриншоты не нужны (`TARGETED_DEVICE_FAMILY = 1`).
