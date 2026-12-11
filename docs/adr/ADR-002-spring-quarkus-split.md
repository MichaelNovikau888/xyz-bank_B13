# ADR-002: Разделение стека — Spring Boot для core-процессинга, Quarkus для event-driven сервисов

**Статус:** Принято  
**Дата:** 2026-04  
**Автор:** Team Lead / Архитектор  
**Контекст:** XYZ-Bank, 10 микросервисов

---

## Контекст и проблема

При старте проекта встал вопрос выбора фреймворка. Два очевидных кандидата:
**Spring Boot 3.x** и **Quarkus 3.x**. Использование обоих выглядит как
«зоопарк технологий» — но у этого решения есть строгое обоснование.

---

## Рассмотренные варианты

### Вариант A: Только Spring Boot

**Преимущества:**
- Единый стек — вся команда работает с одним фреймворком
- Богатая экосистема: Spring Security, Spring Data JPA, Spring Cloud

**Недостатки:**
- Spring Boot не является реактивным по умолчанию.
  SmallRye Reactive Messaging (Kafka) значительно зрелее в Quarkus.
- Для event-driven сервисов (notification, history) тяжёлый контекст
  Spring-приложения избыточен — он тянет Security, MVC и десятки автоконфигураций,
  которые не нужны.
- Hibernate Panache в Quarkus даёт более лаконичный код для простых CRUD-сервисов.

### Вариант B: Только Quarkus

**Преимущества:**
- Единый стек, реактивность из коробки

**Недостатки:**
- **Spring Security** не имеет прямого аналога в Quarkus той же зрелости
  для stateful JWT + Role-based авторизации, которая нужна в authorization-service.
- **Spring Data JPA** с его Specification API используется в account-service
  для сложных динамических запросов — аналог в Quarkus (Panache) менее выразителен
  для таких сценариев.
- Команда имела экспертизу в Spring Boot — переход на 100% Quarkus для core-сервисов
  создал бы риски в начале проекта.

### Вариант C: Осознанное разделение по типу нагрузки — **Выбран**

---

## Решение

**Чёткая граница по характеру сервиса:**

| Категория | Фреймворк | Сервисы | Причина |
|-----------|-----------|---------|---------|
| **Core-процессинг** | Spring Boot 3.x | account, antifraud, authorization, transfer, payment-api | Сложная бизнес-логика, Spring Security, Spring Data JPA Specification, Outbox pattern с @Transactional |
| **Event-driven / Read** | Quarkus 3.x | history, notification, profile, public-info, report | Реактивный Kafka (SmallRye), простой CRUD, малый footprint, CDI Interceptors |

### Почему это не «зоопарк»

**Зоопарк** — это когда разные технологии используются **без причины**, случайно,
или потому что разные разработчики принесли свои предпочтения.

**Наше разделение** — стратегическое:

1. **Spring Boot → authorization-service**: Spring Security с JWT,
   `UserDetailsService`, `PasswordEncoder`, OAuth2-ready — это зрелый,
   battle-tested стек для auth. Аналог в Quarkus (Vert.x Security)
   потребовал бы значительно больше кастомного кода.

2. **Spring Boot → account/transfer**: `@Transactional` + JPA + Outbox в одной
   транзакции — стандартный паттерн. Spring Data `JpaRepository` с
   `Specification` API для динамических фильтров используется в account.

3. **Quarkus → notification-service**: Kafka consumer + Redis + Email + FCM.
   SmallRye Reactive Messaging с `@Incoming` / `@Blocking` / `@ActivateRequestContext`
   — элегантное решение без callback hell. Spring Kafka потребовал бы больше boilerplate.

4. **Quarkus → history/report**: read-heavy сервисы, PostgreSQL партиционирование,
   `AgroalDataSource` для replica reads. Hibernate Panache лаконичнее для
   простых entity-репозиториев.

5. **Quarkus → public-info**: CDI Interceptors (`@Auditable`) без конфликтов с Kafka —
   проверено и задокументировано. Spring AOP + Kafka в одном сервисе создаёт
   конфликты с proxy-механизмами.

### Взаимодействие между сервисами

Все 10 сервисов общаются **только через Kafka и REST** — внутренние детали
фреймворка не видны снаружи. Это ключевое свойство микросервисной архитектуры:
потребителю всё равно, на чём написан producer.

```
account-service (Spring)  →  [Kafka: account.events]  →  history-service (Quarkus)
transfer-service (Spring) →  [Kafka: transfer.events] →  notification-service (Quarkus)
authorization (Spring)    →  [Kafka: audit.logs]      →  history-service (Quarkus)
```

---

## Последствия

- **Общая кодовая база**: одинаковые DTO для событий (`ErrorEvent`, `AuditDto`)
  копируются в каждый сервис — нет общего shared-module, чтобы не создавать
  tight coupling между сервисами.
- **CI/CD**: два типа Dockerfile (`Dockerfile.jvm` для Quarkus, стандартный
  для Spring Boot) — минимальная разница в pipeline.
- **Onboarding**: новый разработчик должен знать оба фреймворка. Митигируется
  тем, что Spring Boot — индустриальный стандарт, а Quarkus имеет схожие концепции (CDI ≈ Spring DI, Panache ≈ Spring Data).
- При необходимости любой Quarkus-сервис можно переписать на Spring Boot
  (и наоборот) без изменения контрактов Kafka-топиков.

---

## Ссылки

- [Quarkus CDI Reference](https://quarkus.io/guides/cdi-reference)
- [SmallRye Reactive Messaging](https://smallrye.io/smallrye-reactive-messaging/)
- [Spring Security Architecture](https://spring.io/guides/topicals/spring-security-architecture)


