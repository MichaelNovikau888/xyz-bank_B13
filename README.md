# XYZ-Bank — банк на микросервисах

Портфолио-проект: небольшой банк, разложенный на 10 микросервисов.
Клиенты регистрируются сами, получают счета и карты, совершают платежи. Операционисты и администрация видят данные
любых клиентов. Каждый запрос проверяется по токену и роли, платежи проходят антифрод, о событиях приходят
уведомления, по событиям строятся отчёты и журнал истории.

**Стек:** Java 17 · Maven multi-module · Spring Boot 3.2 (5 сервисов) · Quarkus 3.8 (5 сервисов) · PostgreSQL 15 ·
Apache Kafka · Redis · Liquibase · JWT (HS256).

> **Язык.** Документация и комментарии в проекте — на русском. Правила работы с кодом — в [CLAUDE.md](CLAUDE.md).

**Содержание:**
[1. Что делает система](#1-что-делает-система) ·
[2. Как устроено](#2-как-устроено) ·
[3. Микросервисы](#3-микросервисы) ·
[4. Общие модули](#4-общие-модули) ·
[5. Основные потоки](#5-основные-потоки) ·
[6. Безопасность](#6-безопасность) ·
[7. Инфраструктура и база данных](#7-инфраструктура-и-база-данных) ·
[8. Запуск](#8-запуск) ·
[9. Проверка и тесты](#9-проверка-и-тесты) ·
[10. Мониторинг](#10-мониторинг) ·
[11. Ограничения и известные расхождения](#11-ограничения-и-известные-расхождения) ·
[12. Документы и структура репозитория](#12-документы-и-структура-репозитория)

---

## 1. Что делает система

Три роли (в токене — `ROLE_USER`, `ROLE_OPERATOR`, `ROLE_ADMIN`) и посетитель без токена:

| Кто | Что может |
|---|---|
| **Посетитель** (без токена) | регистрируется, входит; смотрит публичную информацию банка: реквизиты, отделения, банкоматы, лицензии, сертификаты |
| **Клиент** (`USER`) | видит **только своё**: профиль, счета, карты, платежи, уведомления, отчёты; выпускает карту на свой счёт, блокирует её, меняет лимиты; создаёт платежи от своего имени; регистрирует push-токен устройства |
| **Операционист** (`OPERATOR`) | читает данные **любого** клиента (профиль, счета, карты, платежи, отчёты, уведомления); видит списки всех счетов, платежей и профилей, отчёты по банку и журнал истории; блокирует и разблокирует любые карты. Не меняет профили, не открывает счета, не создаёт платежи |
| **Администрация** (`ADMIN`) | всё, что операционист, и ещё: открывает счета, выпускает карты и меняет лимиты любому клиенту, создаёт / удаляет / восстанавливает профили, удаляет карты, управляет персоналом (создаёт `OPERATOR` и `ADMIN`, меняет роль, блокирует учётные записи) |

Принцип — **запрет по умолчанию** (deny by default): любой адрес требует действующий токен, если он явно не объявлен
публичным. Решение «можно ли этому пользователю смотреть данные этого клиента» принимается в одном месте
(`AccessPolicy` из общего модуля), а не копируется по сервисам. Когда персонал читает чужие данные, это записывается
в аудит (см. [раздел 6](#6-безопасность)).

**Клиентом считается владелец профиля.** Идентификатор клиента в системе — `profileId` (число); он лежит в токене и
подставляется в адреса вида `/api/v1/clients/{profileId}/…`.

---

## 2. Как устроено

```
 Клиент / персонал ──REST + JWT──►  authorization   :8087   регистрация, вход, выдача JWT, учётные записи персонала
                       │
                       ├─────────►  account         :8085   счета и банковские карты
                       ├─────────►  payment-api     :8079   приём платежей клиентов
                       ├─────────►  profile-service :8094   профили клиентов
                       ├─────────►  notification    :8082   история уведомлений, push-токен
                       ├─────────►  report-service  :8083   отчёты по платежам и переводам
                       ├─────────►  history-service :8084   журнал событий (только персонал)
                       └─────────►  public-info     :8095   публичная информация банка (GET — без токена)

 Между собой сервисы общаются через Kafka (события, outbox):

   authorization ──auth.user.registered──► profile-service ──profile.created──► authorization
   payment-api ──payment.antifraud.check──► antifraud ──payment.antifraud.response──► payment-api
   платежи, переводы, карты ──► notification, report, history   (кому что — в разделе 3)
   сервисы ──audit.logs, error.logs──► history-service
   account, payment-api ──staff.access──► аудит доступа персонала (читателя у топика пока нет)

 Единственный прямой REST-вызов между сервисами: notification-service → profile-service (GET /api/profiles/{id}),
 чтобы узнать email клиента. Ещё notification-service обращается к внешнему Firebase (FCM) для push.
```

**Гибридный стек.** Spring Boot — там, где нужны Spring Security, JPA и транзакции с outbox (account, antifraud,
authorization, transfer, payment-api). Quarkus — для событийных и «читающих» сервисов (notification, report, history,
profile, public-info). Обоснование — [ADR-002](docs/adr/ADR-002-spring-quarkus-split.md). Quarkus-сервисы запускаются в
JVM-режиме, не native ([ADR-001](docs/adr/ADR-001-quarkus-jvm-vs-native.md)).

**Общие приёмы.**
- *Одна БД PostgreSQL, у каждого сервиса своя схема*; миграции — Liquibase в каждом сервисе.
- *Outbox.* События пишутся в таблицу `outbox_events` в той же транзакции, что и изменение данных; отдельный
  планировщик отправляет их в Kafka. Так событие не теряется, если Kafka недоступна в момент записи.
- *Единый формат ошибки* `{"code":"…","message":"…","timestamp":"…"}` (`UNAUTHORIZED`, `ACCESS_DENIED`, `NOT_FOUND`,
  `BAD_REQUEST`, `CONFLICT`, …).
- *Пагинация:* `page` (с 0) и `size` (по умолчанию 20; верхнюю границу задаёт сервис); ответ
  `{"content":[…],"total":N,"page":0,"size":20}`.

---

## 3. Микросервисы

Сводная таблица. Базовый адрес = `http://localhost:<порт><context-path>`.

| Сервис | Стек | Порт | context-path | Схема БД | Одной строкой |
|---|---|---|---|---|---|
| [authorization](#31-authorization) | Spring Boot | 8087 | `/api/authorization` | `authorization` | регистрация, вход, JWT, персонал |
| [account](#32-account) | Spring Boot | 8085 | `/api/account` | `account` | счета и карты |
| [payment-api](#33-payment-api) | Spring Boot | 8079 | — | `payment` | платежи клиентов |
| [antifraud](#34-antifraud) | Spring Boot | 8086 | `/api/anti-fraud` | `anti_fraud` | решение по сумме: пропустить / проверить / блокировать |
| [transfer](#35-transfer) | Spring Boot | 8092 | `/api/transfer` | `transfer` | переводы (сейчас без входа) |
| [profile-service](#36-profile-service) | Quarkus | 8094 | — | `profile` | профили клиентов, паспорт, адреса |
| [notification-service](#37-notification-service) | Quarkus | 8082 | — | `notification` | email и push по событиям |
| [report-service](#38-report-service) | Quarkus | 8083 | — | `report` | отчёты за день / неделю / месяц |
| [history-service](#39-history-service) | Quarkus | 8084 | — | `history` | журнал событий банка |
| [public-info](#310-public-info) | Quarkus | 8095 | — | `public_info` | публичная информация банка |

Ниже — по каждому: что делает, REST (кто может вызвать), Kafka, данные. В колонке «Кто» `self` — клиент для своего
`profileId`, `staff` — `OPERATOR` и `ADMIN`.

### 3.1 authorization

**Что делает.** Единственный выдаёт токены. Регистрирует клиентов, проверяет пароль при входе, ведёт учётные записи
персонала. После регистрации клиент получает статус `PENDING_PROFILE`; когда profile-service создаст профиль, клиент
становится `ACTIVE` и может войти (до этого вход даёт `409 PROFILE_PENDING`). Первый администратор создаётся при старте
из переменных `BOOTSTRAP_ADMIN_EMAIL` и `BOOTSTRAP_ADMIN_PASSWORD`, если в БД ещё нет ни одного `ADMIN`.
Вход ограничен: 5 неудачных попыток за 15 минут на один email → `429` (счётчик в памяти одного экземпляра сервиса).

| Метод и путь (после `/api/authorization`) | Кто | Что |
|---|---|---|
| `POST /api/v1/auth/register` | все | регистрация клиента; роль в теле запроса игнорируется |
| `POST /api/v1/auth/login` | все | email + пароль → JWT |
| `GET /api/v1/auth/me` | любой токен | данные текущего пользователя |
| `POST /api/v1/admin/users` | `ADMIN` | создать сотрудника (`OPERATOR` / `ADMIN`) |
| `GET /api/v1/admin/users` | `ADMIN` | список учётных записей |
| `PATCH /api/v1/admin/users/{id}/role` | `ADMIN` | сменить роль сотрудника |
| `PATCH /api/v1/admin/users/{id}/status` | `ADMIN` | `ACTIVE` / `BLOCKED` |

**Kafka.** Публикует `auth.user.registered` (через outbox). Читает `profile.created` и активирует клиента. Принимает
команды `user.create`, `user.update`, `user.delete`, `user.get`, `user.get.all` (ответы — в `*.response`).
**Данные:** `users`, `audit`, `outbox_events`.
**Запуск:** профиль `local` обязателен (`-Dspring.profiles.active=local`): порт, context-path и БД заданы только в нём.

### 3.2 account

**Что делает.** Банковские счета и карты клиентов. Счёт открывает администратор; карту клиент выпускает на свой счёт.
Номер карты в событиях маскируется. Каждое чтение чужих данных персоналом пишется в аудит (`staff.access`).

| Метод и путь (после `/api/account`) | Кто | Что |
|---|---|---|
| `GET /api/v1/clients/{profileId}/accounts` | self, staff | счета клиента |
| `GET /api/v1/accounts/{id}` | владелец, staff | счёт по id (чужой счёт для клиента — `404`) |
| `GET /api/v1/accounts` | staff | все счета, постранично |
| `POST /api/v1/clients/{profileId}/accounts` | `ADMIN` | открыть счёт клиенту |
| `GET /api/v1/clients/{profileId}/cards` | self, staff | карты клиента |
| `POST /api/cards` | `USER` (на свой счёт), `ADMIN` | выпустить карту |
| `GET /api/cards/{id}`, `GET /api/cards/account/{accountId}` | владелец, staff | карта / карты счёта |
| `PATCH /api/cards/{id}/block` | владелец, staff | заблокировать |
| `PATCH /api/cards/{id}/unblock` | staff | разблокировать |
| `PUT /api/cards/{id}/limit` | `USER` (своя), `ADMIN` | изменить лимиты |
| `DELETE /api/cards/{id}` | `ADMIN` | удалить карту |

**Kafka.** Принимает команды `account.create`, `account.update`, `account.delete`, `account.get`, `account.get-by-id`;
токен `ADMIN` передаётся в заголовке `Authorization`, ответы уходят в `external.account.*`. Публикует события карт
`card.created`, `card.blocked`, `card.unblocked`, `card.limit.changed`, а также `audit.logs`, `error.logs`, `staff.access`.
**Данные:** `account_details`, `credit_card`, `audit`, `outbox_events`.

### 3.3 payment-api

**Что делает.** Принимает платежи клиентов и ведёт их статусы. Платёж создаёт только клиент и только от своего имени
(`profileId` берётся из токена). Ключ идемпотентности строит сервер из клиента, получателя, суммы, валюты и 3-секундного
окна: повторный запрос с теми же данными в одном окне возвращает уже созданный платёж, а не создаёт второй. Новый платёж
получает статус `CREATED` и уходит на проверку в antifraud.

| Метод и путь | Кто | Что |
|---|---|---|
| `POST /api/v1/payments` | `USER` | создать платёж: `recipientAccount` (20 цифр), `amount` ≥ 0,01, `currency` (3 символа), `description` (≤ 500) |
| `GET /api/v1/payments` | staff | все платежи, постранично |
| `GET /api/v1/payments/{paymentId}` | владелец, staff | платёж по id (чужой для клиента — `404`) |
| `GET /api/v1/payments/by-key/{key}` | `USER` | свой платёж по ключу идемпотентности |
| `GET /api/v1/clients/{profileId}/payments` | self, staff | платежи клиента |

**Статусы.** После ответа antifraud: `BLOCK` → `FAILED`; `ALLOW` и `REVIEW` → `PROCESSING`. Статусы `COMPLETED` и
`CANCELLED` в enum есть, но никакой код их не выставляет — списание и завершение платежа пока не реализованы.
**Kafka.** Публикует (через outbox) `payment.antifraud.check`, `payment.created`, `payment.events`, `account.events`,
`audit.logs`, `staff.access`; `payment.status.changed` отправляет напрямую. Читает `payment.antifraud.response`.
**Данные:** `payments`, `outbox_events` (схему `payment` создаёт сам сервис миграцией Liquibase).
Swagger: `http://localhost:8079/swagger-ui/index.html`.

### 3.4 antifraud

**Что делает.** Решает судьбу платежа или перевода **только по сумме**:

| Сумма | Решение | Оценка риска |
|---|---|---|
| ≤ 10 000 | `ALLOW` | 10 |
| > 10 000 и ≤ 50 000 | `REVIEW` (ручная проверка) | 55 |
| > 50 000 | `BLOCK` | 90 |
| ошибка анализа | `REVIEW` | 50 |

Повторный запрос по тому же платежу не пересчитывается: результат берётся из ранее сохранённого.
REST-адресов нет — сервис работает только через Kafka.
**Kafka.** Читает `payment.antifraud.check` и `transfer.antifraud.check`; отвечает в `payment.antifraud.response` и
`transfer.antifraud.response` (напрямую, без outbox). События аудита уходят в `audit.logs` через outbox.
**Данные:** `suspicious_account_transfers`, `suspicious_card_transfer`, `suspicious_phone_transfers`, `audit`, `outbox_events`.

### 3.5 transfer

**Что делает.** Предназначен для переводов по номеру счёта, карты и телефона: хранит переводы, отправляет их на
проверку в antifraud и по ответу ставит статус `COMPLETED`, `REVIEW` или `BLOCKED`, после чего публикует события для
уведомлений, отчётов и истории.
**Ограничение: у сервиса нет входа.** Нет ни REST-контроллера, ни Kafka-слушателя, которые создавали бы перевод;
слушатель один — ответ antifraud `transfer.antifraud.response`. Поэтому в текущей версии переводы клиентам недоступны,
а «транзакции клиента» в системе — это платежи (payment-api).
**Kafka.** Публикует (через outbox) `transfer.antifraud.check`, `transfer.events`, `transfer.notification`,
`audit.logs`; ошибки — в `error.logs`.
**Данные:** `account_transfer`, `card_transfer`, `phone_transfer`, `audit`, `outbox_events`.

### 3.6 profile-service

**Что делает.** Профили клиентов: личные данные, паспорт, адреса регистрации и проживания. Профиль клиента создаётся
автоматически: сервис читает `auth.user.registered`, создаёт профиль и публикует `profile.created` (через outbox) —
по нему authorization активирует клиента. Удаление «мягкое»: запись помечается (`deleted_at`, `deleted_by`) и может быть
восстановлена.

| Метод и путь | Кто | Что |
|---|---|---|
| `GET /api/profiles` | staff | список профилей |
| `GET /api/profiles/{id}` | self, staff | профиль по id |
| `POST /api/profiles` | `ADMIN` | создать профиль |
| `PUT /api/profiles/{id}` | self, `ADMIN` | изменить профиль (операционист не может) |
| `DELETE /api/profiles/{id}` | `ADMIN` | мягко удалить |
| `POST /api/profiles/{id}/restore` | `ADMIN` | восстановить |

**Kafka.** Читает `auth.user.registered`, команды `profile.create|update|delete|get` и
`account.details.create|update|delete|get`; публикует `profile.created`, `audit.logs`, `error.logs`.
**Данные:** `profile`, `passport`, `registration`, `actual_registration`, `account_details_id`, `audit`, `outbox_events`.

### 3.7 notification-service

**Что делает.** Сообщает клиенту о событиях: приветствие после регистрации, создание и смена статуса платежа, итоги
перевода, выпуск / блокировка / разблокировка карты и смена лимитов. Каналы: email (SMTP; локально — MailHog) и push
(Firebase Cloud Messaging). Email клиента берёт у profile-service (кэш в Redis на 1 час). Redis же защищает от повторной
отправки при повторной доставке события из Kafka и хранит push-токены (30 дней).

| Метод и путь | Кто | Что |
|---|---|---|
| `GET /api/v1/notifications/{clientId}` | self, staff | история уведомлений клиента (только итоговые статусы), постранично |
| `POST /api/v1/push/register` | `USER` (свой), `ADMIN` | зарегистрировать push-токен устройства |

**Kafka.** Читает `payment.created`, `payment.status.changed`, `transfer.notification`,
`card.created|blocked|unblocked|limit.changed`, `auth.user.registered`.
**Данные:** `notification_records`, `email_templates`; Redis.
**Настройка:** адрес profile-service — `PROFILE_SERVICE_URL`; значение по умолчанию в конфиге устарело (см. [раздел 11](#11-ограничения-и-известные-расхождения)).

### 3.8 report-service

**Что делает.** Копит отчётные строки по платежам и переводам из событий Kafka и отдаёт агрегаты. Таблицы разбиты на
месячные партиции (`PartitionScheduler` создаёт новые при старте и раз в месяц). CSV-выгрузка дневного отчёта
(`/bank/daily`) читает данные через отдельное подключение `replica` (реплика БД, порт 5434 по умолчанию; без реплики —
запуск с `DB_REPLICA_PORT=5433`).

| Метод и путь (после `/api/v1/reports`) | Кто | Что |
|---|---|---|
| `/client/{clientId}/payments/day`, `/transfers/day` | self, staff | платежи / переводы клиента за день |
| `/client/{clientId}/summary/day`, `/summary/week`, `/summary/month` | self, staff | сводка по клиенту |
| `/bank/payments/day`, `/bank/transfers/day` | staff | по всему банку за день |
| `/bank/summary/day`, `/summary/week`, `/summary/month` | staff | сводка по банку |
| `/bank/daily?date=…`, `/bank/partitions/health` | staff | CSV-отчёт за день; состояние партиций |

**Kafka.** Читает `payment.created`, `payment.status.changed`, `transfer.notification`.
**Данные:** `payment_reports`, `transfer_reports` (партиционированные).

### 3.9 history-service

**Что делает.** Единый журнал событий банка для расследований: складывает всё, что приходит в топики аудита, платежей,
переводов, счетов и ошибок. Дубли отсеиваются по хэшу содержимого (`content_hash`). Читать журнал может только персонал.

| Метод и путь (после `/api/history`) | Кто | Что |
|---|---|---|
| `GET /` | staff | все события, новые первыми, постранично (`page`, `size`) |
| `GET /service/{name}` | staff | события сервиса |
| `GET /type/{eventType}` | staff | события по типу |
| `GET /transfer/{transferAuditId}` | staff | события перевода |
| `GET /recent` | staff | последние события |

**Kafka.** Читает `audit.logs`, `transfer.events`, `account.events`, `payment.events`, `error.logs`, а также очереди
недоставленных `audit-logs-dlq` и `error-logs-dlq`. **Данные:** `history`.

### 3.10 public-info

**Что делает.** Публичный справочник банка: реквизиты, отделения, банкоматы, сертификаты, лицензии. Чтение (`GET`) открыто
без токена. Изменения — по токену персонала; каждое изменение пишется в собственный журнал.

| Метод и путь (после `/api/public-info`) | Кто | Что |
|---|---|---|
| `GET /bank-details`, `/branches`, `/atms`, `/certificates`, `/licenses` (и `/{id}`) | все | чтение |
| `POST`, `PUT /{id}`, `DELETE /{id}` на тех же путях | staff | изменение (см. примечание) |
| `GET /audits`, `/audits/{id}`, `/audits/by-entity-type`, `/audits/by-entity-json` | staff | журнал изменений |

> По матрице доступа изменять публичную информацию должен только `ADMIN`; в коде проверка пропускает и `OPERATOR`.
> Расхождение записано в спецификации как открытый вопрос владельцу — пока действует поведение кода.

**Kafka.** Читает команды `public-info.{bank|branch|atm|certificate|license}.{create|update|delete}`; публикует
`public-info.<сущность>.events`, `audit.logs`, `public-info.error-logs`.
**Данные:** `bank_details`, `branch`, `atm`, `certificate`, `license`, `audit`.
В `docker-compose.yml` сервис закомментирован — запускается отдельно.

---

## 4. Общие модули

Папка `common/` — безопасность в одном месте, чтобы сервисы не повторяли её каждый по-своему.

| Модуль | Для кого | Что внутри |
|---|---|---|
| `bank-security-core` | все | выпуск и проверка JWT (`JwtIssuer`, `JwtVerifier`), роли, `BankPrincipal`, **`AccessPolicy`** — правило «кому чьи данные», запись аудита персонала (`StaffAccessAuditor`), `TestTokens` для тестов |
| `bank-security-spring` | Spring-сервисы | фильтр Bearer-токена, цепочка Spring Security с запретом по умолчанию, `BankAccess` для `@PreAuthorize`, форматы ответов 401 / 403 (`ApiError`), `SecurityCoverage` — проверка, что у каждого метода контроллера есть правило доступа |
| `bank-security-quarkus` | Quarkus-сервисы | то же для Quarkus: `BankJwtFilter`, `BankAccess` (`requireSelfOrStaff`, `requireStaff`, `requireAdmin`), `ExceptionMapper` |

Секрет подписи токенов — `JWT_SECRET_KEY` — один на все сервисы, значения по умолчанию нет: без него сервис не
стартует.

---

## 5. Основные потоки

### 5.1 Регистрация клиента

1. `POST /api/authorization/api/v1/auth/register` → в `users` появляется запись `PENDING_PROFILE`, в outbox —
   событие `auth.user.registered`.
2. Это событие читают два сервиса: profile-service создаёт профиль и публикует `profile.created`; notification-service
   отправляет клиенту приветствие (email и push).
3. authorization читает `profile.created`, записывает `profileId` и переводит клиента в `ACTIVE`.
4. `POST …/api/v1/auth/login` → JWT (`sub` = id пользователя, `profileId`, `authorities`, срок жизни 60 минут по умолчанию).
   Пока шаг 3 не прошёл, вход возвращает `409 PROFILE_PENDING`.

### 5.2 Платёж

1. Клиент: `POST /api/v1/payments` → платёж `CREATED` и в одной транзакции события в outbox.
2. payment-api → `payment.antifraud.check` → antifraud решает по сумме → `payment.antifraud.response`.
3. payment-api меняет статус (`FAILED` или `PROCESSING`) и публикует `payment.status.changed` и `payment.events`.
4. notification-service шлёт email и push, report-service учитывает платёж в отчётах, history-service пишет журнал.

### 5.3 Аудит доступа персонала

Каждый раз, когда `OPERATOR` или `ADMIN` читает данные клиента по `{profileId}` или по id чужого объекта, сервис пишет
строку лога `STAFF_ACCESS actor=… role=… action=… resource=… targetProfileId=…`. Сервисы **account** и **payment-api**
дополнительно кладут событие в outbox → топик `staff.access` (ключ — `targetProfileId`; читателя у топика пока нет).
Quarkus-сервисы пишут только лог. Доступ клиента к своим данным не аудируется.

---

## 6. Безопасность

- **JWT (HS256).** Поля: `iss` = `xyzbank-authorization`, `aud` = `xyzbank` (настраиваются), `sub` = id пользователя,
  `profileId` (у клиента; у персонала нет), `authorities` (одна из трёх ролей), `typ` = `access`, `jti`, `iat`, `exp`.
  Любое нарушение (подпись, срок, издатель, аудитория, тип, роли) → `401`.
- **Коды ответов.** `401` — токена нет или он недействителен; `403` — роль не подходит или чужой `{profileId}` в пути;
  `404` — объекта нет **или** он чужой для клиента (существование не раскрывается); `409` — конфликт состояния
  (email занят, профиль ещё не создан); `429` — слишком много неудачных входов.
- **Ошибки валидации** (`@Valid`) проверяются раньше ролей, поэтому проверять запрет по роли нужно с корректным телом.
- **Секреты.** В репозитории их нет. Первый администратор и секрет токенов задаются через `.env` (см. [раздел 8](#8-запуск)).
- **Логи.** Токены, пароли, хэши, полные номера карт и CVV в логи не пишутся — только идентификаторы.
- **Kafka-команды** `account.*` проверяют токен `ADMIN` в заголовке `Authorization`. Сама Kafka работает без аутентификации
  (PLAINTEXT) — это учебная конфигурация.

---

## 7. Инфраструктура и база данных

`docker-compose.yml` поднимает **только инфраструктуру**; сами сервисы запускаются из IntelliJ IDEA или Maven.

| Контейнер | Порт на хосте | Зачем |
|---|---|---|
| `xyzbank-db` (PostgreSQL 15) | 5433 | БД всех сервисов; схемы создаёт `init-schemas.sql` при первом старте тома |
| `xyzbank-db-replica` | 5434 | реплика для `report-service` (может не подниматься; см. [docs/E2E.md](docs/E2E.md)) |
| `xyzbank-redis` | 6379 | кэш и дедупликация в notification-service |
| `xyzbank-zookeeper`, `xyzbank-kafka` | 2181, 9092 | брокер событий |
| `xyzbank-kafka-setup` | — | разово создаёт часть топиков и завершается |
| `xyzbank-kafdrop` | 9000 | просмотр топиков Kafka |
| `xyzbank-mailhog` | 1025 (SMTP), **8027** (веб-интерфейс) | перехват писем notification-service |
| `xyzbank-prometheus` | 9090 | метрики |
| `xyzbank-grafana` | 3000 | дашборды (`xyz-bank-business.json`) |

**Схемы БД** (один PostgreSQL `localhost:5433`, база и пользователь `postgres`):

| Схема | Сервис | Ключевые таблицы |
|---|---|---|
| `authorization` | authorization | `users`, `audit`, `outbox_events` |
| `account` | account | `account_details`, `credit_card`, `audit`, `outbox_events` |
| `payment` | payment-api | `payments`, `outbox_events` |
| `anti_fraud` | antifraud | `suspicious_*_transfer(s)`, `audit`, `outbox_events` |
| `transfer` | transfer | `account_transfer`, `card_transfer`, `phone_transfer`, `audit`, `outbox_events` |
| `profile` | profile-service | `profile`, `passport`, `registration`, `actual_registration`, `account_details_id`, `audit`, `outbox_events` |
| `notification` | notification-service | `notification_records`, `email_templates` |
| `report` | report-service | `payment_reports`, `transfer_reports` |
| `history` | history-service | `history` |
| `public_info` | public-info | `bank_details`, `branch`, `atm`, `certificate`, `license`, `audit` |

> Имя схемы `authorization` — зарезервированное слово PostgreSQL, поэтому в SQL оно пишется в кавычках: `"authorization"`.
> Схему `payment` создаёт миграция самого payment-api; в `init-schemas.sql` остались неиспользуемые `fastpay` и
> `public_bank_information`.

**Топики Kafka** — по сервисам выше. Полная карта — [KAFKA_TOPOLOGY.md](KAFKA_TOPOLOGY.md) и
[KAFKA_TOPICS_REFERENCE.txt](KAFKA_TOPICS_REFERENCE.txt); эти два файла частично устарели, при расхождении верьте коду.

---

## 8. Запуск

Нужны: JDK 17, Maven, Docker Desktop. Основная среда разработки — Windows + Git Bash + IntelliJ IDEA.

### 8.1 Переменные окружения

Секретов по умолчанию в репозитории нет: без `JWT_SECRET_KEY` сервисы не стартуют.

1. `cp .env.example .env` — файл `.env` в git не попадает (он в `.gitignore`).
2. Сгенерируйте секрет (Base64 от ≥ 32 байт): `openssl rand -base64 48` — и впишите в `JWT_SECRET_KEY=`.
3. Заполните `BOOTSTRAP_ADMIN_EMAIL` и `BOOTSTRAP_ADMIN_PASSWORD` (первый администратор); при необходимости — `JWT_TTL_MINUTES` (по умолчанию 60).
4. Загрузите переменные в **текущее** окно: `set -a; source .env; set +a` (`docker compose` читает `.env` сам).
   Переменные живут только в окне, где их экспортировали, — делайте это в каждом окне, где запускается сервис.

`JWT_SECRET_KEY` должен быть **одинаковым** во всех сервисах.

| Переменная | Для кого | Описание |
|---|---|---|
| `JWT_SECRET_KEY` | все сервисы | секрет подписи JWT |
| `JWT_TTL_MINUTES` | authorization | срок жизни токена, минуты (по умолчанию 60) |
| `BOOTSTRAP_ADMIN_EMAIL`, `BOOTSTRAP_ADMIN_PASSWORD` | authorization | первый администратор |
| `PROFILE_SERVICE_URL` | notification-service | адрес profile-service (например `http://localhost:8094`) |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_REPLICA_PORT` | Quarkus-сервисы | подключение к БД (по умолчанию `localhost:5433/postgres`, реплика 5434) |
| `REDIS_HOST`, `REDIS_PORT`, `MAIL_HOST`, `MAIL_PORT`, `FCM_URL` | notification-service | Redis, SMTP, Firebase |

### 8.2 Инфраструктура

```bash
docker compose up -d bank-db redis zookeeper kafka kafka-setup     # минимум для работы сервисов
docker compose up -d                                               # или всё сразу (+ Kafdrop, MailHog, Prometheus, Grafana)
```

Если порты 5433 или 9092 недоступны на Windows (диапазоны Hyper-V) — см. `docs/E2E.md`, п. 2.

### 8.3 Общие модули и сервисы

Один раз (и после изменений в `common/`) — из корня проекта:

```bash
mvn -q -DskipTests -pl common/bank-security-core,common/bank-security-spring,common/bank-security-quarkus install
```

> Не ставьте `MSYS_NO_PATHCONV=1` перед `mvn` — в Git Bash Maven перестаёт запускаться.

**Порядок запуска:** authorization → profile-service → account → payment-api → report-service → history-service →
notification-service → public-info. (antifraud и transfer для проверки доступа не нужны; antifraud нужен, чтобы платёж
менял статус.)

```bash
# Spring Boot — из корня проекта
mvn -pl spring-boot-services/authorization org.springframework.boot:spring-boot-maven-plugin:3.2.2:run -Dspring-boot.run.profiles=local
mvn -pl spring-boot-services/account       org.springframework.boot:spring-boot-maven-plugin:3.2.2:run -Dspring-boot.run.profiles=local
mvn -pl spring-boot-services/payment-api   org.springframework.boot:spring-boot-maven-plugin:3.2.2:run
mvn -pl spring-boot-services/antifraud     org.springframework.boot:spring-boot-maven-plugin:3.2.2:run -Dspring-boot.run.profiles=local

# Quarkus — каждый в своём окне; -Ddebug=false обязателен (иначе второй сервис займёт тот же порт отладки 5005)
cd profile-service-quarkus   && mvn quarkus:dev -Ddebug=false     # :8094
cd report-service            && mvn quarkus:dev -Ddebug=false     # :8083
cd history-service-quarkus   && mvn quarkus:dev -Ddebug=false     # :8084
cd notification-service      && PROFILE_SERVICE_URL=http://localhost:8094 mvn quarkus:dev -Ddebug=false   # :8082
cd public-info-quarkus       && mvn quarkus:dev -Ddebug=false     # :8095
```

В IntelliJ IDEA сервисы можно запускать из интерфейса: для Spring-сервисов задайте `JWT_SECRET_KEY` (и для authorization —
`BOOTSTRAP_ADMIN_*`) в переменных окружения конфигурации запуска и профиль `local`. Подробности и разбор типовых
ошибок — в [docs/E2E.md](docs/E2E.md).

### 8.4 Swagger

| Сервис | Адрес |
|---|---|
| authorization | http://localhost:8087/api/authorization/swagger-ui/index.html |
| account | http://localhost:8085/api/account/swagger-ui/index.html |
| payment-api | http://localhost:8079/swagger-ui/index.html |
| notification, report, history, profile, public-info | `http://localhost:<порт>/q/swagger-ui` (порты — в таблице раздела 3) |

---

## 9. Проверка и тесты

### 9.1 Сквозная проверка доступа на живых сервисах

Скрипт `scripts/e2e-access-check.sh` (bash + curl + jq) проходит по матрице доступа (кто какой адрес может вызвать и
какой код получает), регистрирует двух клиентов и сотрудника, проверяет аудит `staff.access`, останавливается на первом
расхождении и печатает таблицу результатов. Токены, пароли и хэши в вывод не попадают.

```bash
export BOOTSTRAP_ADMIN_EMAIL=… BOOTSTRAP_ADMIN_PASSWORD=…     # те же значения, что у authorization
LOG=/tmp/account.log bash scripts/e2e-access-check.sh          # LOG — лог account для проверки STAFF_ACCESS (необязательно)
```

Полная инструкция — подготовка, порядок окон, расшифровка каждой строки таблицы, разбор «если красно» —
в [docs/E2E.md](docs/E2E.md).

Другие скрипты в `scripts/`: `smoke-b6-valid-token.sh` (смоук payment-api), `smoke-b7-b8.sh` (смоук account),
`test-authorization.sh` (безопасный прогон тестов authorization), `check-fixes.sh` (проверка, что правки лежат в дереве),
`MintToken.java` (выпуск тестового токена).

### 9.2 Автотесты

```bash
mvn -q -pl <модуль> -am test                 # один модуль, например spring-boot-services/payment-api (нужен Docker — Testcontainers)
mvn -fae test 2>&1 | tee /tmp/regression.log # все модули; -fae не останавливает сборку на первом упавшем модуле
```

Интеграционные тесты поднимают PostgreSQL и Kafka в Testcontainers. Токены в тестах выпускает только `TestTokens` из
`bank-security-core`. Часть тестов вне блоков безопасности (`transfer`, `antifraud`, часть `account`) красная
или не компилируется — это записано в спецификации как известное состояние.

---

## 10. Мониторинг

- **Prometheus:** http://localhost:9090 · **Grafana:** http://localhost:3000 · **Kafdrop:** http://localhost:9000 ·
  **MailHog:** http://localhost:8027
- Spring-сервисы отдают метрики через Actuator, Quarkus — через `/q/metrics`. Правила оповещений — в `monitoring/alerts/`.
- Порты в `monitoring/prometheus.yml` для части сервисов устарели (см. раздел 11): пока их не поправили, часть целей
  в Prometheus будет «down».

---

## 11. Ограничения и известные расхождения

Это то, что проверено по коду и конфигам; полный список находок и бэклог — в спецификации проекта (SPEC §9–§11, ведётся
владельцем отдельно и в репозиторий не входит).

- **Переводы недоступны:** у `transfer` нет входа (см. 3.5).
- **Жизненный цикл платежа не завершён:** `COMPLETED` и `CANCELLED` никто не выставляет, списания со счёта нет.
- **Антифрод простой:** решение только по сумме.
- **Устаревшие порты в конфигах:** `notification-service` по умолчанию ищет profile-service на `8089` (реальный порт — `8094`);
  в шапке `docker-compose.yml` указаны `history :8088` и `profile :8089` (реальные `8084` и `8094`); в
  `monitoring/prometheus.yml` цели `report-service`, `notification-service`, `history-service`, `profile-service` указывают
  на `8089`, `8087`, `8086`, `8088` (реальные `8083`, `8082`, `8084`, `8094`).
- **`authorization` без профиля `local` не работает:** в отличие от account, antifraud и transfer, профиль не включён
  по умолчанию.
- **Хранение карт:** CVV задаёт клиент и хранится как BCrypt от трёх цифр, номер карты — открытым текстом (в событиях маскируется).
- **Kafka без аутентификации** (PLAINTEXT); команды `profile.*` и `account.details.*` токен не проверяют.
- **Лимит неудачных входов** считается в памяти одного экземпляра и по email.
- **Фронтенд** `frontend/index.html` — черновик; по записи в спецификации вызывает несуществующие эндпоинты, рабочим клиентом
  не считается.
- **Dev-значения в конфигах** (пароль БД локального стенда, SipHash-ключи идемпотентности, ключ FCM `test-key`) годятся
  только для локальной разработки.

---

## 12. Документы и структура репозитория

| Документ | О чём |
|---|---|
| [docs/E2E.md](docs/E2E.md) | сквозная приёмка доступа: подготовка, запуск скрипта, разбор результатов |
| [docs/adr/ADR-001-quarkus-jvm-vs-native.md](docs/adr/ADR-001-quarkus-jvm-vs-native.md) | почему Quarkus в JVM-режиме |
| [docs/adr/ADR-002-spring-quarkus-split.md](docs/adr/ADR-002-spring-quarkus-split.md) | почему два фреймворка |
| [CLAUDE.md](CLAUDE.md) | правила работы с кодом (для ИИ-ассистента и разработчиков) |
| [KAFKA_TOPOLOGY.md](KAFKA_TOPOLOGY.md), [KAFKA_TOPICS_REFERENCE.txt](KAFKA_TOPICS_REFERENCE.txt) | карта топиков (частично устарела) |
| [.env.example](.env.example) | шаблон переменных окружения |

```
xyz-bank/
├── pom.xml                         агрегатор (без parent: Spring и Quarkus несовместимы по BOM)
├── common/
│   ├── bank-security-core/         JWT, роли, AccessPolicy, TestTokens
│   ├── bank-security-spring/       адаптер для Spring Security
│   └── bank-security-quarkus/      адаптер для Quarkus
├── spring-boot-services/           parent: spring-boot-starter-parent 3.2.2
│   ├── authorization/  :8087
│   ├── account/        :8085
│   ├── payment-api/    :8079
│   ├── antifraud/      :8086
│   └── transfer/       :8092
├── profile-service-quarkus/  :8094
├── notification-service/     :8082
├── report-service/           :8083
├── history-service-quarkus/  :8084
├── public-info-quarkus/      :8095
├── monitoring/                     prometheus.yml, alerts/, grafana/
├── scripts/                        e2e-access-check.sh и смоук-скрипты
├── docs/                           E2E.md, adr/
├── frontend/                       черновик интерфейса
├── docker-compose.yml              инфраструктура
└── init-schemas.sql                схемы БД при первом старте
```
