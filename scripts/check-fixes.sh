#!/usr/bin/env bash
# Проверяет, что правки D12/D14 реально лежат в вашем дереве проекта.
# Запуск из любого места:  bash scripts/check-fixes.sh
cd "$(dirname "$0")/.." || exit 1
bad=0
chk() {  # chk <описание> <файл> <фиксированная подстрока>
  if [ -f "$2" ] && grep -qF -- "$3" "$2"; then
    printf '  OK        %s\n' "$1"
  else
    printf '  ОТСУТСТВУЕТ  %s  (%s)\n' "$1" "$2"; bad=1
  fi
}
echo "Проверка правок в: $(pwd)"
A=spring-boot-services/authorization
chk "Kafka: ErrorHandlingDeserializer в KafkaConfig"  "$A/src/main/java/com/bank/authorization/config/KafkaConfig.java"            "ErrorHandlingDeserializer.class"
chk "Kafka: регрессионный тест потребителя"           "$A/src/test/java/com/bank/authorization/config/KafkaRequestConsumerPropsTest.java" "garbage_doesNotThrow"
chk "Postgres: схема в кавычках"                      "$A/src/test/resources/db/init-authorization-schema.sql"                     'IF NOT EXISTS "authorization"'
chk "H2: create_namespaces в application-test"        "$A/src/test/resources/application-test.properties"                          "hbm2ddl.create_namespaces=true"
chk "Quarkus: resteasy-reactive (server) в test-scope" "common/bank-security-quarkus/pom.xml"                                         "<artifactId>resteasy-reactive</artifactId>"
if [ $bad -eq 0 ]; then echo "ВСЁ НА МЕСТЕ — можно запускать тесты."; else echo "ПРАВКИ НЕ ПРИМЕНЕНЫ — тесты запускать рано (см. ПРИМЕНЕНИЕ ПАТЧА)."; fi
exit $bad

