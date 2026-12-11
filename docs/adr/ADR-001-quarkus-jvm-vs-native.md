# ADR-001: Quarkus — JVM Mode вместо Native Image

**Статус:** Принято  
**Дата:** 2026-04  
**Автор:** Team Lead / Архитектор  
**Контекст:** XYZ-Bank, Quarkus-сервисы: history, notification, profile, public-info, report

---

## Контекст и проблема

Quarkus поддерживает два режима запуска:
- **JVM mode** — стандартный JAR на OpenJDK, JIT-компиляция во время работы
- **Native Image** — бинарник через GraalVM AOT-компиляцию, мгновенный старт

При проектировании сервисов встал вопрос: стоит ли переходить на Native Image
ради низкого Cold Start?

---

## Рассмотренные варианты

### Вариант A: Native Image (GraalVM AOT)

**Преимущества:**
- Cold Start: 50–200 мс vs 3–8 секунд на JVM
- RSS memory в 2–4 раза ниже в момент старта
- Привлекателен для Serverless (AWS Lambda, Knative)

**Недостатки:**
- **Peak throughput ниже**: JIT накапливает профили выполнения и оптимизирует
  горячие пути. AOT-бинарник работает на фиксированном коде без runtime-оптимизаций.
  На нагруженных payment-сценариях разница достигает 30–50% по RPS.
- **Сборка 10–20 минут** на CI/CD против 1–2 минут для JVM.
  При 10 Quarkus-сервисах это +150 минут к pipeline.
- **Рефлексия**: Jackson, Hibernate, MapStruct используют рефлексию.
  Каждая библиотека требует `reflect-config.json`. При обновлении зависимостей
  конфиги ломаются — debugging занимает часы.
- **Нет JMX / Flight Recorder**: стандартные инструменты профилирования JVM
  недоступны в native. Диагностика production-инцидентов критически затруднена.
- **Ограниченная поддержка библиотек**: jjwt 0.11.5 (используем для JWT),
  некоторые режимы Hibernate ORM требуют дополнительных конфигураций.

### Вариант B: JVM Mode (OpenJDK 17+) — **Выбран**

**Преимущества:**
- **JIT-оптимизации**: HotSpot C2 оптимизирует горячие пути на основе реальных
  данных. Для долгоживущих сервисов (uptime часы/дни) JIT стабильно обгоняет AOT.
- **ZGC (OpenJDK 17+)**: паузы GC < 1 мс на heap до 16 ТБ.
  Для payment-сервисов с требованием P99 < 100 мс это критично.
- **Полный tooling**: JMX, JFR (Java Flight Recorder), async-profiler,
  Heap Dump — стандартный инструментарий работает без изменений.
- **Сборка 1–2 минуты**: быстрый feedback loop в CI/CD.
- **Отсутствие reflection-config головной боли**: все библиотеки работают
  из коробки, без ручных конфигураций GraalVM.
- **Dev Experience**: Quarkus Dev Mode (hot reload) работает только на JVM.

**Недостатки:**
- Cold Start 3–8 секунд — неприемлемо для Serverless, но **наши сервисы
  работают как long-running процессы** в Kubernetes, где Pod перезапускается
  редко (rolling update, не per-request).

---

## Решение

**Выбран Вариант B: JVM Mode на OpenJDK 17.**

Ключевое обоснование: **XYZ-Bank — это финансовая платформа, а не Serverless-функции.**

| Критерий | Native | JVM 17 | Победитель |
|----------|--------|---------|-----------|
| Peak throughput | ~70% | 100% | **JVM** |
| Cold Start | 100–200ms | 3–8s | **Native** |
| CI/CD время сборки | 10–20 min | 1–2 min | **JVM** |
| Диагностика prod | ⚠️ Ограничена | ✅ Полная | **JVM** |
| Совместимость либ | ⚠️ Требует настройки | ✅ Из коробки | **JVM** |
| Паузы GC (ZGC) | N/A | < 1 ms | **JVM** |

Cold Start важен для Serverless. Наши сервисы в Kubernetes работают **непрерывно**
и масштабируются горизонтально — там Cold Start не является узким местом.

---

## Последствия

- В `pom.xml` каждого Quarkus-сервиса сохранён `<profile id="native">` —
  его можно активировать через `-Pnative` при необходимости (например, для
  CLI-утилит или миграционных скриптов).
- Docker-образы собираются через `Dockerfile.jvm` (стандартный Quarkus-шаблон).
- При смене модели деплоя на Serverless (AWS Lambda) решение подлежит пересмотру.

---

## Ссылки

- [Quarkus Native Guide](https://quarkus.io/guides/building-native-image)
- [JVM vs Native performance comparison](https://quarkus.io/blog/native-and-jit-mode/)
- [ZGC overview — OpenJDK 17](https://openjdk.org/jeps/376)


