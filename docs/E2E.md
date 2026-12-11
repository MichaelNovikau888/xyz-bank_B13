# E2E: сквозная приёмка доступа (блок B13)

Как поднять стенд из Docker и восьми сервисов и прогнать `scripts/e2e-access-check.sh`. Скрипт проходит по HTTP
настоящую цепочку «bootstrap-ADMIN → OPERATOR → клиенты A и B → счета → платежи» и сверяет матрицу доступа из SPEC §2
на всех сервисах с токенами, которые выдал только `authorization`.

> **Статус документа.** Написан без запуска на настоящем стенде: в среде, где готовился блок, не было Docker и Maven.
> Команды сверены с `docker-compose.yml`, `application*.yaml`/`application.properties` и `pom.xml`, логика скрипта
> проверена на локальных заглушках сервисов (это проверка скрипта, а не сервисов). Первый настоящий прогон подтвердит
> документ; расхождения исправляйте здесь же.

Содержание: [1. Подготовка](#1-подготовка) · [2. Инфраструктура](#2-инфраструктура) · [3. Сервисы](#3-сервисы-порядок-порты-команды) ·
[4. Запуск скрипта](#4-запуск-скрипта) · [5. Что проверяет скрипт](#5-что-проверяет-скрипт) · [6. Если красно](#6-если-красно) ·
[7. Ловушки среды](#7-ловушки-среды) · [8. Остановка и очистка](#8-остановка-и-очистка)

---

## 1. Подготовка

### 1.1 Что нужно на машине

| Что | Зачем | Проверка |
|---|---|---|
| JDK 17 | проект компилируется под Java 17 (Maven может работать и на JDK 21 — это нормально) | `java -version` |
| Maven (из `PATH` или из папки установки IntelliJ IDEA) | сборка и запуск сервисов; `mvnw` в проекте не работает | `mvn -v` |
| Docker Desktop | PostgreSQL, Kafka, Redis | `docker compose version` |
| Git Bash | скрипт написан на bash; PowerShell и cmd не подходят | — |
| `curl` | входит в Git Bash | `curl --version` |
| `jq` | **не входит в Git Bash.** `winget install jqlang.jq` либо скачать `jq-windows-amd64.exe` с jqlang.github.io, переименовать в `jq.exe` и положить в `C:\Program Files\Git\usr\bin\` | `jq --version` |
| `openssl` | генерация секрета; входит в Git Bash | `openssl version` |

Сервисов восемь JVM плюс Docker — закройте лишнее. Если IntelliJ запускает терминал не в Git Bash: *Settings → Tools →
Terminal → Shell path* — путь к `C:\Program Files\Git\bin\bash.exe`.

### 1.2 Переменные окружения

Значений по умолчанию в репозитории нет: без `JWT_SECRET_KEY` сервис не стартует (так и задумано).

```bash
# один раз: секрет (Base64 от ≥32 байт) в файле вне проекта
openssl rand -base64 48 > ~/.xyzbank-dev-secret

# в КАЖДОМ окне терминала — и там, где запускается сервис, и там, где запускается скрипт
export JWT_SECRET_KEY="$(cat ~/.xyzbank-dev-secret)"
export JWT_TTL_MINUTES=60
export BOOTSTRAP_ADMIN_EMAIL='admin@example.com'         # любой ваш адрес
export BOOTSTRAP_ADMIN_PASSWORD='<придумайте пароль>'    # в файлы проекта не записывать
```

- `JWT_SECRET_KEY` — один и тот же во всех сервисах. Скрипту он не нужен: токены он получает входом.
- `BOOTSTRAP_ADMIN_*` читает только `authorization` и только пока в БД нет ни одного ADMIN. Скрипту они нужны всегда —
  с теми же значениями, с которыми стартовал `authorization`. Если администратор уже есть (старая БД), переменные при старте
  игнорируются, и скрипт войдёт только с паролем существующего админа. Для приёмки берите чистые тома (раздел 2).
- Переменные живут только в окне, где их экспортировали (№46). Открыли новое окно — экспортируйте заново.
- Если берёте значения из `.env` (`set -a; source .env; set +a`), проверьте окончания строк: файл с CRLF добавит `\r`
  к значениям и сломает секрет. Лечение: `sed -i 's/\r$//' .env`.

### 1.3 Общие модули

Из корня проекта (там, где корневой `pom.xml`):

```bash
mvn -q -DskipTests -pl common/bank-security-core,common/bank-security-spring,common/bank-security-quarkus install
```

Без этого сервисы не найдут общие библиотеки (№38). **Не ставьте `MSYS_NO_PATHCONV=1` перед `mvn`** — Maven в Git Bash
перестаёт запускаться (№46).

---

## 2. Инфраструктура

Для приёмки — чистые тома: пустая БД и пустые топики.

```bash
docker compose down -v
docker compose up -d bank-db redis zookeeper kafka kafka-setup
docker compose ps
```

(`docker-compose` — то же самое.) Что нужно из `docker-compose.yml`:

| Контейнер | Порт на хосте | Зачем |
|---|---|---|
| `xyzbank-db` (PostgreSQL 15) | 5433 | БД всех сервисов; схемы создаёт `init-schemas.sql` при первом старте тома |
| `xyzbank-redis` | 6379 | `notification-service`: токены push (строка 31 таблицы) |
| `xyzbank-zookeeper`, `xyzbank-kafka` | 9092 | события между сервисами, outbox, аудит `staff.access` |
| `xyzbank-kafka-setup` | — | разово создаёт часть топиков и завершается (`Exited (0)` — норма) |

Не нужны для приёмки: `kafdrop` (:9000, просмотр топиков), `mailhog`, `prometheus`, `grafana`; `antifraud` и `transfer`
не запускаются. Реплика `bank-db-replica` (:5434) нужна только CSV-отчёту `report-service`; в таблице приёмки её нет.
Если реплика не поднимается или шумит в логе (`Connection refused … 5434`) — запустите `report-service` с
`DB_REPLICA_PORT=5433` (читает основную БД).

**Проверка, что инфраструктура готова:**

```bash
docker compose ps                       # xyzbank-db и xyzbank-kafka — healthy
docker exec xyzbank-db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "\dn"'
docker exec xyzbank-kafka kafka-topics --bootstrap-server localhost:9092 --list
```

- В `\dn` должны быть схемы `account`, `anti_fraud`, `authorization`, `history`, `profile`, `transfer`,
  `public_bank_information`, `fastpay`, `notification`, `report`, `public_info`. Нет `authorization` или других схем после
  неё — том инициализировался старым `init-schemas.sql` (до исправления №117) или не был чистым: `docker compose down -v`
  и снова `up`. Схему `payment` создаёт сам `payment-api` (№39).
- Топики `payment.*`, `transfer.*`, `account.events`, `card.*`, `audit.logs`, `error.logs` создаёт `kafka-setup`. Топики
  `auth.user.registered`, `profile.created` и `staff.access` в нём не перечислены — их создаёт брокер при первом обращении
  (включено `KAFKA_AUTO_CREATE_TOPICS_ENABLE`). Это нормально.

**Порты 5433 и 9092 (№35).** На Windows они бывают в диапазонах, зарезервированных Hyper-V/WSL, и тогда `docker compose up`
пишет `ports are not available … forbidden by its access permissions`. Проверка: `netsh int ipv4 show excludedportrange protocol=tcp`.
Лечение — зарезервировать порты за собой (cmd от администратора, не Git Bash), после чего перезапустить Docker Desktop:

```
net stop winnat
netsh int ipv4 add excludedportrange protocol=tcp startport=5433 numberofports=1
netsh int ipv4 add excludedportrange protocol=tcp startport=9092 numberofports=1
net start winnat
```

---

## 3. Сервисы: порядок, порты, команды

Нужны восемь сервисов, каждый в своём окне Git Bash (из корня проекта, переменные из п. 1.2 экспортированы в каждом).
Порядок важен: `authorization` первым, затем `profile-service` — до запуска скрипта он должен быть полностью поднят, иначе
профили клиентов появятся уже после ожидания в 60 с.

| Окно | Сервис | Тип | Порт | Базовый URL (его знает скрипт) |
|---|---|---|---|---|
| 1 | authorization | Spring Boot | 8087 (управление 8187) | `http://localhost:8087/api/authorization` |
| 2 | profile-service-quarkus | Quarkus | 8094 | `http://localhost:8094` |
| 3 | account | Spring Boot | 8085 (управление 8185) | `http://localhost:8085/api/account` |
| 4 | payment-api | Spring Boot | 8079 | `http://localhost:8079` |
| 5 | report-service | Quarkus | 8083 | `http://localhost:8083` |
| 6 | history-service-quarkus | Quarkus | 8084 | `http://localhost:8084` |
| 7 | notification-service | Quarkus | 8082 | `http://localhost:8082` |
| 8 | public-info-quarkus | Quarkus | 8095 | `http://localhost:8095` |

### 3.1 Spring Boot (окна 1, 3, 4)

```bash
# окно 1 — authorization. Профиль local ОБЯЗАТЕЛЕН: он задаёт порт 8087, context-path и БД
mvn -pl spring-boot-services/authorization org.springframework.boot:spring-boot-maven-plugin:3.2.2:run -Dspring-boot.run.profiles=local

# окно 3 — account; вывод в файл нужен скрипту для проверки staff.access (переменная LOG)
mvn -pl spring-boot-services/account org.springframework.boot:spring-boot-maven-plugin:3.2.2:run -Dspring-boot.run.profiles=local 2>&1 | tee /tmp/account.log

# окно 4 — payment-api
mvn -pl spring-boot-services/payment-api org.springframework.boot:spring-boot-maven-plugin:3.2.2:run
```

В логе `account` при каждом создании счёта будет ошибка `Missing required header 'operationType'` — это №67, на приёмку
не влияет.

### 3.2 Quarkus (окна 2, 5, 6, 7, 8)

`-Ddebug=false` обязателен: иначе каждый dev-режим займёт порт отладки 5005, и второй сервис не стартует.

```bash
# окно 2
cd profile-service-quarkus && mvn quarkus:dev -Ddebug=false
# окно 5
cd report-service && mvn quarkus:dev -Ddebug=false
# окно 6
cd history-service-quarkus && mvn quarkus:dev -Ddebug=false
# окно 7 — адрес profile-service задаётся явно: по умолчанию в конфиге стоит устаревший 8089 (№118)
cd notification-service && PROFILE_SERVICE_URL=http://localhost:8094 mvn quarkus:dev -Ddebug=false
# окно 8
cd public-info-quarkus && mvn quarkus:dev -Ddebug=false
```

Каждая команда начинается с `cd` от корня проекта — открывайте новое окно в корне.

### 3.3 Запуск из IntelliJ IDEA вместо терминала

Откройте корневой `pom.xml` как Maven-проект. Spring-сервисы: *Run → Edit Configurations → Spring Boot*, в поле
*Active profiles* — `local` (для `authorization` и `account`), в *Environment variables* — `JWT_SECRET_KEY=…;BOOTSTRAP_ADMIN_EMAIL=…;BOOTSTRAP_ADMIN_PASSWORD=…`
(у каждой конфигурации свои; задайте в шаблоне). Для `account` на вкладке *Logs* включите *Save console output to file* и
используйте этот файл как `LOG`. Quarkus-сервисы: конфигурация *Maven*, *Working directory* — папка модуля, команда
`quarkus:dev -Ddebug=false`, переменные окружения те же. Общие модули всё равно нужно один раз установить (п. 1.3).

### 3.4 Как проверить, что сервисы поднялись

Скрипт сам делает это первым шагом (любой HTTP-код считается «отвечает», нет ответа — код возврата 2). Вручную:

```bash
for u in \
  http://localhost:8087/api/authorization/api/v1/auth/me \
  http://localhost:8085/api/account/api/v1/accounts \
  http://localhost:8079/api/v1/payments \
  http://localhost:8094/api/profiles \
  http://localhost:8082/api/v1/notifications/0 \
  http://localhost:8083/api/v1/reports/bank/summary/day \
  http://localhost:8084/api/history/recent \
  http://localhost:8095/api/public-info/branches; do
  printf '%s  %s\n' "$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 "$u")" "$u"
done
```

Ожидание: `401` у первых семи, `200` у `public-info`. `000` — сервис не отвечает (порт, профиль, переменные).
Управление Spring-сервисов: `http://localhost:8187/actuator/health` (authorization), `http://localhost:8185/actuator/health`
(account), `http://localhost:8079/actuator/health` (payment-api). В Quarkus `/q/health/live` есть у report, notification и
public-info.

---

## 4. Запуск скрипта

В отдельном окне, из корня проекта, с теми же `BOOTSTRAP_ADMIN_*`, что у `authorization`:

```bash
LOG=/tmp/account.log bash scripts/e2e-access-check.sh 2>&1 | tee /tmp/e2e-access-check.log; echo "код возврата: ${PIPESTATUS[0]}"
```

Справка по переменным: `bash scripts/e2e-access-check.sh -h`.

| Переменная | Значение по умолчанию | Назначение |
|---|---|---|
| `BOOTSTRAP_ADMIN_EMAIL`, `BOOTSTRAP_ADMIN_PASSWORD` | **нет** | администратор, с которого начинается сценарий |
| `AUTH_URL`, `ACCOUNT_URL`, `PAYMENT_URL`, `PROFILE_URL`, `NOTIFY_URL`, `REPORT_URL`, `HISTORY_URL`, `PUBLICINFO_URL` | адреса из таблицы п. 3 | где искать сервисы |
| `LOG` | не задана | лог `account` (строка `STAFF_ACCESS`) |
| `KAFKA_CONTAINER` | `xyzbank-kafka` | контейнер, из которого читается топик `staff.access` |
| `WAIT_PROFILE_SEC` | 60 | сколько ждать появления профиля клиента |
| `CURL_MAX_TIME` | 30 | таймаут одного запроса, с |

Проверка `staff.access` (строка 28) идёт по двум источникам, достаточно любого: `LOG` и/или топик `staff.access`
(читается через `docker exec` и консольный консьюмер Kafka, если контейнер запущен). Нет ни того, ни другого — код 2 с
сообщением «не удалось проверить staff.access»; строка не пропускается. Записи считаются разницей «после минус до», так что
старые записи прежних прогонов не мешают.

### Коды возврата

| Код | Значение |
|---|---|
| 0 | все проверки совпали |
| 1 | первое несовпадение: таблица напечатана до этой строки включительно, дальше ничего не выполнялось |
| 2 | предусловия: нет `BOOTSTRAP_ADMIN_*`, нет `jq`/`curl`, сервис не отвечает, нечем проверить `staff.access` |
| 3 | подготовка сценария не удалась (вход админа, создание OPERATOR, регистрация, профиль не появился, счёт, платёж) |

### Пример вывода (формат; числа у вас будут другими)

```
== Подготовка ==
  ADMIN входит (роли: ADMIN)
  OPERATOR создан и входит (роли: OPERATOR)
  клиенты A и B зарегистрированы; жду профили (до 60 с на каждого)
  клиент A: вход 200 через ~4 с
  клиент B: вход 200 через ~0 с
  profileId: A=100, B=101

== Проверки (первое несовпадение останавливает прогон) ==
 No   service  request                                            who  want  got    result
 ------------------------------------------------------------------------------------------------------
 1    account  GET /api/v1/clients/{PA}/accounts                  -    401   401    OK
 ...
 9    account  GET /api/v1/clients/{PB}/accounts                  A    403   403    OK
 ...
 28   staff    STAFF_ACCESS targetProfileId={PB}                  OP   >=1   log+1 topic+3 OK

ИТОГ: OK — совпали все проверки: 45 из 45 (строки таблицы №1–41; предупреждений: 0). Код возврата 0.
```

Несовпадение выглядит так (под строкой — код ответа, `code` и начало тела; токены, хэши и длинные числа вырезаются):

```
 9    account  GET /api/v1/clients/{PB}/accounts                  A    403   200    FAIL
       └─ ответ: code=  тело: []

ИТОГ: прогон остановлен на первом несовпадении — выполнено проверок 9 из 45, совпало 8; остальные не выполнялись. Код возврата 1.
```

Токены, пароли и хэши скрипт не печатает; в таблицу и в вывод они не попадают.

### Повторный запуск

Безопасен: email клиентов и операторов, номера счетов и получатели платежей уникальны на запуск (метка времени и случайная
часть), поэтому второй прогон на том же стенде даёт тот же результат. Платёж в `payment-api` получает ключ идемпотентности
от самого сервиса (клиент + получатель + сумма + валюта + окно 3 с), поэтому уникальность обеспечивает уникальный получатель.
Для приёмки «на чистом стенде»: `docker compose down -v`, снова п. 2 и п. 3, затем скрипт. Не делайте вручную неверных
входов подряд: после 5 неудач за 15 минут на один email вход отвечает 429 (лимит в памяти `authorization`; перезапуск
сервиса его сбрасывает). Сам скрипт неверных паролей не использует.

### Ручной просмотр аудита

```bash
grep "STAFF_ACCESS" /tmp/account.log | tail -n 5
docker exec xyzbank-kafka kafka-console-consumer --bootstrap-server localhost:9092 --topic staff.access --from-beginning --timeout-ms 10000 --property print.key=true
```

`TimeoutException` в конце вывода консьюмера — штатный выход. Ключ записи в топике — `targetProfileId`. Топик общий для
`account` и `payment-api`: различайте по полю `resource`.

---

## 5. Что проверяет скрипт

Сценарий: вход bootstrap-ADMIN → ADMIN создаёт OPERATOR (`POST /api/v1/admin/users`) → регистрируются клиенты A и B →
скрипт опрашивает вход до 200 (409 `PROFILE_PENDING` — ждать) → ADMIN открывает по счёту A и B → A и B создают по платежу
→ таблица. Роли в таблице: `—` без токена, A и B — клиенты (USER), OP — OPERATOR, AD — ADMIN. Пути — фактические
(`@RequestMapping`/`@Path`), не сокращённые из SPEC. Для строк 401 и 403 дополнительно проверяется `code` в теле
(`UNAUTHORIZED`, `ACCESS_DENIED`); если сервис `code` не отдаёт, строка получает `OK*` и предупреждение.

| № | Запрос (сервис) | Кто | Ожидание |
|---|---|---|---|
| 1–7 | защищённый запрос без токена: `GET /api/v1/clients/{PA}/accounts` (account), `GET /api/v1/payments` (payment-api), `GET /api/profiles/{PA}` (profile), `GET /api/v1/notifications/{PA}` (notification), `GET /api/v1/reports/bank/summary/day` (report), `GET /api/history/recent` (history), `POST /api/v1/admin/users` (authorization) | — | 401 |
| 8 | `GET /api/v1/clients/{PA}/accounts` | A | 200 |
| 9 | `GET /api/v1/clients/{PB}/accounts` | A | 403 |
| 10 | `GET /api/v1/clients/{PB}/accounts` | OP | 200 |
| 11 | `GET /api/v1/clients/{PB}/payments` | A | 403 |
| 12 | `GET /api/v1/clients/{PB}/payments` | OP, AD | 200 |
| 13 | `GET /api/v1/payments` | A | 403 |
| 14 | `GET /api/v1/payments` | OP | 200 |
| 15 | `POST /api/v1/payments` (валидное тело) | OP | 403 |
| 16 | `GET /api/profiles/{PB}` | A | 403 |
| 17 | `GET /api/profiles/{PB}` | OP | 200 |
| 18 | `PUT /api/profiles/{PB}` (валидное тело) | OP | 403 |
| 19 | `GET /api/v1/notifications/{PB}` | A | 403 |
| 20, 21 | `GET /api/v1/reports/bank/summary/day` | A / OP | 403 / 200 |
| 22, 23 | `GET /api/history/recent` | A / OP | 403 / 200 |
| 24, 25 | `POST /api/v1/admin/users` (валидное тело) | OP / AD | 403 / **201** |
| 26 | `GET /api/public-info/branches` (public-info) | — | 200 |
| 27 | `DELETE /api/public-info/branches/1` | — | 401 |
| 28 | запись `STAFF_ACCESS` с `targetProfileId = PB` после строк 10, 12, 17 (лог `account` и/или топик `staff.access`) | OP читал данные B | запись есть |
| 29, 30 | `GET /api/v1/notifications/{PA}` / `{PB}` | A / OP | 200 / 200 |
| 31 | `POST /api/v1/push/register` со своим `clientId` | A | 200 |
| 32 | `POST /api/v1/push/register` с `clientId = PB` | A | 403 |
| 33 | `POST /api/v1/push/register` | OP | 403 |
| 34 | `GET /api/v1/reports/client/{PA}/summary/day` | A | 200 |
| 35, 36 | `GET /api/v1/reports/client/{PB}/summary/day` | A / OP | 403 / 200 |
| 37 | `GET /api/v1/reports/bank/summary/day` | AD | 200 |
| 38 | `GET /api/history/recent` | AD | 200 |
| 39 | `DELETE /api/public-info/branches/1` | A | 403 |
| 40 | `GET /api/public-info/audits` | — / A / OP | 401 / 403 / 200 |
| 41 | `GET /q/health/live` (public-info, report) | — | 200 |

Строки 29–41 добавлены к таблице SPEC §8 B13 по результатам B11 и B12. Отличия от SPEC и от design B13:

- **Строка 25: 201, не 200.** `AdminUserController` отвечает 201 на создание сотрудника (так записано в «Итоге» B5); SPEC указывал 200.
- **Строка 33: только OPERATOR.** ADMIN на `POST /api/v1/push/register` сейчас получает 200 на любой `clientId` (Q14, решение владельца не принято); проверять «ADMIN → 403» нельзя.
- **Строка 39: только USER.** Мутации справочников `public-info` сейчас доступны OPERATOR и ADMIN (Q13, не решён); «OPERATOR → 403» не проверяется.
- **Строка 41: `/q/health/live`, а не `/q/health`.** Общий `/q/health` включает проверки БД и Kafka и может быть красным из-за среды; доступ без токена проверяется на liveness. Расширение health подключено только в report, public-info и notification; скрипт проверяет два из них (public-info и report, как в design B13), в profile и history такой строки быть не может.
- **Тела запросов** взяты из DTO: у строк 15, 18, 24, 25 и 31–33 тело валидное, потому что `@Valid` срабатывает раньше проверки роли (№90, №107) и иначе вернулся бы 400, а не 403.
- **Строка 28.** В логе `account` ожидается +1 запись (чтение счетов B оператором), в топике +3 (ещё две от `payment-api`: OPERATOR и ADMIN читали платежи B). Если в топике меньше трёх, строка получает `OK*` с предупреждением (событие outbox может прийти позже), но не падает.

Не входит в скрипт: сквозной путь «платёж → событие → уведомление» (находки №101 и №111 остаются открытыми), Kafka-команды
(`account.*`, `profile-*-in`, `user.*`) и всё, что не относится к матрице доступа.

---

## 6. Если красно

### 6.1 Ошибка среды или ошибка блока

Красная строка таблицы — это находка, а не повод править код сервиса «по ходу»: запишите в SPEC §9 строку таблицы, сервис и
ответ. Сначала исключите среду:

1. **Код 2 или 3** — это не приёмка, а среда или подготовка: сервис не запущен, не те переменные, профиль не появился.
2. **Код 1 на всех строках одного сервиса, начиная со строки 8 (`401` вместо `200`)** — токен не принят: почти всегда разный
   `JWT_SECRET_KEY` в окнах (№46), реже расхождение контракта токена (`iss`, `aud`, `authorities`, `profileId`, SPEC §3).
3. **Код 1 на одной строке** — вероятная ошибка матрицы доступа в этом сервисе: смотрите лог сервиса за время запроса.
   Перед правкой убедитесь, что красная строка воспроизводится на свежем стенде.

### 6.2 По симптомам скрипта

| Симптом | Причина и что делать |
|---|---|
| код 2, `authorization` не отвечает | запущен без профиля `local`: порт 8087, context-path и БД задаёт именно он, без него сервис не стартует или слушает не там — №119; запустите с `-Dspring-boot.run.profiles=local` |
| код 2, другой сервис не отвечает | сервис не запущен или упал при старте; смотрите его окно; проверьте порт из таблицы п. 3 |
| код 3, вход ADMIN не удался | пароль не тот, с которым создавался админ, или админ уже существовал: bootstrap срабатывает один раз; чистые тома (п. 2) |
| код 3, 429 при входе | лимит 5 неудач за 15 минут на email; перезапуск `authorization` сбрасывает счётчик |
| код 3, «профиль не появился» | цепочка `auth.user.registered` → `profile-service` → `profile.created` → `authorization`; смотрите лог `profile-service` (`RegistrationConsumer`), затем `authorization` (`ProfileCreatedListener`); `profile-service` должен быть запущен до скрипта; см. №53, №92, №93; повторный запуск регистрирует новых клиентов |
| код 3, создание счёта или платежа | тело и ответ напечатаны (без секретов); `account`: номер счёта и `bankDetailsId` должны быть уникальны в БД; `payment-api`: Kafka и схема `payment` (№39) |
| код 2, «не удалось проверить staff.access» | задайте `LOG=/tmp/account.log` (`account` запущен через `tee`) или поднимите Kafka из `docker-compose.yml` |
| строка 28 красная | записи `STAFF_ACCESS` с `targetProfileId = PB` не появились: проверьте, что `LOG` — лог именно того `account`, что обслуживает запросы; что outbox-реле доставляет в топик; `payment-api` пишет в свой лог, не в `LOG` |
| `OK*` в строках 401/403 | сервис ответил верным кодом, но без `code` в теле `ApiError`; не падение, но расхождение с SPEC §4.2 |

### 6.3 По сервисам: что смотреть первым

- **authorization.** Не стартует: нет `JWT_SECRET_KEY` (fail-fast — это правильно) или схемы `authorization` в БД (№117).
  Первые ошибки сборки и тестов этого блока — «Что сломается первым» в «Итогах» B4 и B5 (`UserMapperImpl`, тест «последний ADMIN»).
- **account.** №67 (`AuditConsumer`, `Missing required header 'operationType'`) в логе при каждом создании счёта — не блокер.
  Миграции на БД с таблицами Hibernate — D3, №85.
- **payment-api.** №66 (нестабильный `PaymentIntegrationTest`) касается только тестов. Окно идемпотентности — 3 с.
- **profile-service-quarkus.** Не стартует или сыплет `deployment problems`: сначала №92 (`quarkus-scheduler`, `@Scheduled` в
  `OutboxRelayScheduler`), затем №93 (десериализация POJO при `StringDeserializer`), затем №53. Нет профилей у клиентов — см. выше.
- **history-service-quarkus.** `401` на валидном токене: №96 — `quarkus-smallrye-jwt` в `pom.xml` может перехватывать Bearer
  раньше JAX-RS-фильтра; лечение — убрать зависимость или `quarkus.smallrye-jwt.enabled=false`. №54 касается только тестов.
- **report-service.** Версии Quarkus BOM расходятся с `bank-security-quarkus` (№83); `ResourceInfo` в фильтре аудита. Реплика БД —
  см. п. 2 (`DB_REPLICA_PORT=5433`).
- **notification-service.** №101: клиент `profile-service` ходит без токена и получает 401 — email клиенту не уходит; на таблицу
  не влияет. №111: `client_id` в таблице уведомлений — строка из событий. Нет Redis — упадёт строка 31. Адрес `profile-service`
  задаётся `PROFILE_SERVICE_URL` (№118).
- **public-info-quarkus.** Собран на BOM 3.8.6, `notification-service` — на 3.30.2 (№83). Строки 26, 27, 39–41 не требуют БД с данными.
- **Все Quarkus-сервисы.** Нужен `install` общих модулей (п. 1.3); при ошибке на `bank-security-quarkus` это D14
  (`jandex.idx`, `resteasy-reactive`). Без `JWT_SECRET_KEY` Quarkus-сервисы тоже не стартуют.

---

## 7. Ловушки среды

- **№35** — порты 5433 и 9092 в диапазонах Hyper-V/WSL: п. 2.
- **№38** — `bank-security-core`, `-spring`, `-quarkus` нужно `install`; Spring-сервис запускается командой
  `mvn -pl <сервис> org.springframework.boot:spring-boot-maven-plugin:3.2.2:run`.
- **№46** — `MSYS_NO_PATHCONV=1` перед `mvn` ломает запуск Maven; `JWT_SECRET_KEY` и `BOOTSTRAP_ADMIN_*` живут только в окне, где
  экспортированы. Скрипт сам ставит `MSYS_NO_PATHCONV=1` только перед `docker exec`.
- **№45** — длинные `heredoc` в Git Bash обрываются: файлы больше пары десятков строк создавайте через IDE.
- **Профиль `local`** обязателен для `authorization` (порт 8087, context-path, БД) — №119.
- **`jq` в Windows** может печатать `\r\n`; скрипт убирает `\r`. Если `jq` не найден — п. 1.1.
- **Окончания строк.** Если скрипт был сохранён с CRLF, bash выдаст `$'\r': command not found`: `sed -i 's/\r$//' scripts/e2e-access-check.sh`.
- **Testcontainers.** `client version 1.24 too old` лечится файлом `~/.docker-java.properties` со строкой `api.version=1.44`
  (касается тестов, не стенда).
- **Kafka-топики** `auth.user.registered`, `profile.created`, `staff.access` создаются автоматически (п. 2).
- **Процессы Java в Git Bash:** `tasklist | grep -i java`, `taskkill //F //IM java.exe` (слеши удвоены).

---

## 8. Остановка и очистка

```bash
# сервисы: Ctrl+C в каждом окне (или taskkill //F //IM java.exe)
docker compose down        # остановить инфраструктуру, данные сохранить
docker compose down -v     # и удалить тома: следующий запуск — на чистом стенде
```
