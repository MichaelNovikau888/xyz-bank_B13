# CLAUDE.md — правила работы в репозитории XYZ-Bank

> **For the AI colleague (EN):** this document is written in Russian on purpose. Please write your answers, reports, code comments and every file you create **in Russian**.
> *Note to my AI colleague: please provide your answer in Russian.*
> **Standalone:** this file is self-contained and can be handed over without the other files of the B7 package.

**Куда положить:** `CLAUDE.md` в корень проекта (рядом с корневым `pom.xml`).
**Что здесь:** только правила работы («как»). Что должна делать система — в `SPEC.md`. Что делает конкретный блок — в папке `openspec/changes/<блок>/` (proposal → design → tasks → specs). Файл читается в начале каждой сессии, поэтому он короткий; историю и обоснования сюда не добавлять.

---

## Проект

XYZ-Bank — портфолио-банк на микросервисах: Java 17, Maven multi-module, Spring Boot 3.2.x и Quarkus 3.8.
Общая безопасность: `common/bank-security-core` (JWT, роли, `AccessPolicy`, `TestTokens`), `common/bank-security-spring` (Spring Security-адаптер: фильтр, `BankAccess`, `ApiError`, `SecurityCoverage`).
Роли `USER` / `OPERATOR` / `ADMIN`, запрет по умолчанию (deny by default). Эталонный сервис — `payment-api` (блок B6): остальные блоки повторяют его паттерн (SPEC §5).

## Что читать и чего не читать

1. Этот файл.
2. `SPEC.md`: §1–§6 (контекст) и **свой блок** из §8.
3. Папка change своего блока: `proposal.md`, `design.md`, `tasks.md`, `specs/…/spec.md`. Работай по `tasks.md`.
4. Образец кода — `spring-boot-services/payment-api`: `PaymentController`, `PaymentExceptionHandler`, `OutboxStaffAccessAuditor`, `AbstractIntegrationTest`, `PaymentAccessMatrixTest`, `ControllerSecurityCoverageTest`; для юнит-тестов сервисов — `PaymentServiceTest` (ручная сборка объекта, настоящие метрики на `SimpleMeterRegistry`); для живого смоука — `scripts/smoke-b6-valid-token.sh` и `scripts/MintToken.java`.
5. Не открывай: `llm-context*.md`, `CONTINUATION_PROMPT*.md`, `KAFKA_TOPOLOGY.md`, `KAFKA_TOPICS_REFERENCE.txt` (частично устарели; при конфликте прав **код**), а также сервисы и файлы вне колонки «Читать» твоего блока.
6. Перед стартом сверь статус зависимостей блока в `SPEC.md` §7 (нужно `[x]`) и последний `fix*.md` владельца (сейчас `fix5.md`: в нём базовая линия тестов по всем модулям). Зависимости не выполнены — остановись и сообщи.

## Правила

1. **Блок не расширять.** Нашёл проблему вне блока — запиши строку в SPEC §9 («Находки», формат `Bxx · файл · что · предложение`; нумерация сквозная, продолжай с последнего номера) и иди дальше по плану. Исключение — только то, что явно разрешено в `design.md` блока.
2. **Тесты не ослаблять и не отключать** (`@Disabled` запрещён). Тест закрепляет небезопасное поведение — перепиши под новое поведение и укажи это в «Итоге».
3. **Токены в тестах — только `TestTokens`** из `bank-security-core`. Самодельные `Jwts.builder()` и `@WithMockUser` запрещены: проверяется вся цепочка фильтров с настоящим токеном.
4. **Testcontainers — синглтоны:** контейнеры в `static { …start(); }` базового класса, без `@Testcontainers`/`@Container` (иначе общий Spring-контекст остаётся привязан к остановленным контейнерам и тесты зависают).
5. **Топики Kafka в тестах общие:** искать запись по ключу или значению, а не «первую запись». Не чистить таблицы `deleteAll()` при работающем outbox-реле (гонка) — брать уникальные значения для каждого теста.
6. **Секреты:** никаких значений по умолчанию для `JWT_SECRET_KEY` и паролей в коде и yml. Тестовый секрет — только из `TestTokens.TEST_*`.
7. **Логи:** не писать токены, пароли, хэши, полный номер карты, CVV и DTO целиком (`money`, `passportId`) — только идентификаторы.
8. **Исключения:** в Spring-сервисах не заводить `@ExceptionHandler(Exception.class)` (он превращает 403 в 500). Свой `@RestControllerAdvice` — только для доменных исключений.
9. **Правки спеки:** если поведение системы изменилось — правь SPEC §1–§6 **на месте**, а не дописывай второй абзац. Историю («раньше было так») в SPEC не хранить.
10. **Ответы и файлы — на русском.**

## Репозиторий и копии

В проекте сейчас **нет git** (`fatal: not a git repository`). Поэтому:
- перед работой сделай копию изменяемых модулей (например, `spring-boot-services/account` и корневой `pom.xml`) в соседнюю папку `backup-<блок>-<дата>`;
- веди список изменённых, созданных и удалённых файлов — он нужен для «Итога»;
- если владелец инициализирует git — ветка `spec/<блок>-<имя>`, сообщения коммитов начинаются с кода блока: `B7: …`.

## Запуск и среда (Windows, Git Bash, JDK 17 как цель компиляции)

- Тесты модуля: `mvn -q -pl <модуль> -am test` из корня проекта (нужен Docker — Testcontainers). Точечно: `-Dtest='Класс1,Класс2' -Dsurefire.failIfNoSpecifiedTests=false`. Не присылай весь вывод сборки: нужен текст вокруг первой `[ERROR]` и файл из `target/surefire-reports/`.
- `mvnw` в проекте не работает; Maven берётся из PATH или из папки установки IntelliJ IDEA. Проект собирается под Java 17, но в логах прогонов Maven работает на JDK 21 (`Java 21.0.8`); это нормально, не «чинить».
- Итоговая регрессия: `mvn -fae test 2>&1 | tee /tmp/regression.log` (без `-q`, чтобы были счётчики; `-fae` не останавливает сборку на первом упавшем модуле). Сводка: `grep -A30 "Reactor Summary" /tmp/regression.log`. Базовая линия по каждому модулю — `fix5.md`, шаг 12; красные чужих модулей не трогать, сверять только числа.
- Ручной запуск сервиса: сначала `mvn -q -DskipTests -pl common/bank-security-core,common/bank-security-spring install`, затем `mvn -pl <сервис> org.springframework.boot:spring-boot-maven-plugin:3.2.2:run`. Перед этим в **каждом** окне: `export JWT_SECRET_KEY=$(cat ~/.xyzbank-dev-secret)` (секрет: `openssl rand -base64 48`).
- Проверка аудита на живом сервисе — три уровня: (1) `grep -n "STAFF_ACCESS" /tmp/<сервис>.log` (запуск `… | tee /tmp/<сервис>.log`); (2) таблица outbox сервиса (в `payment-api` — `payment.outbox_events`, в других сверять `\dt <схема>.*`): `docker exec xyzbank-db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT * FROM <схема>.outbox_events ORDER BY 1 DESC LIMIT 10;"'`; (3) топик: `docker exec xyzbank-kafka kafka-console-consumer --bootstrap-server localhost:9092 --topic staff.access --from-beginning --timeout-ms 10000 --property print.key=true` (`TimeoutException` в конце — штатный выход). Топик общий для сервисов: фильтровать по `resource`/`actorUserId`.
- Инфраструктура для ручных запусков: `docker-compose up -d bank-db kafka`. Порты 5433 и 9092 на этой машине зарезервированы вручную (Hyper-V/WSL); `client version 1.24 too old` лечится `~/.docker-java.properties` со строкой `api.version=1.44`.
- В Git Bash нет PowerShell-команд: `tasklist | grep -i java`, `taskkill //F //IM java.exe` (слеши удвоены).
- В скриптах смоука не ставить `MSYS_NO_PATHCONV=1` перед `mvn` (ломает запуск Maven в Git Bash); путь для `-Dmdep.outputFile` передавать через `cygpath -m`. Переменная `JWT_SECRET_KEY` живёт только в окне, где её экспортировали.
- Длинные `heredoc` в Git Bash обрываются: файлы больше пары десятков строк создавай через IDE, а не вставкой в терминал. Шаблоны grep с `$[` — только в одинарных кавычках; `grep -r` с `--exclude-dir=target`.

## Завершение блока

1. Приёмка из `tasks.md` пройдена: команды и их результат записаны; итоговая регрессия сверена с базовой линией из `fix5.md`.
2. В SPEC §7 блок отмечен `[x]`; «Итог» блока заполнен (≤5 строк: что сделано, что отклонилось от плана, что нужно знать следующему блоку) + список изменённых файлов.
3. Новые находки — в SPEC §9.
4. Если решение владельца не получено — работай по значению по умолчанию из `design.md` и укажи это в «Итоге».

