#!/usr/bin/env bash
# Смоук B7 + B8 (SPEC §11, D4–D6) на живом account.
#
# Что делает:
#   D4  выпускает токены ADMIN / OPERATOR / USER (свой профиль 1001) / USER (профиль 1002) через
#       scripts/MintToken.java и проверяет коды ответов REST счетов (B7) и карт (B8);
#   D5  считает события аудита staff.access на трёх уровнях — лог (если задан LOG), таблица outbox,
#       топик Kafka — до и после действий персонала, потом до и после действий, которые аудита давать не должны;
#   D6  проверяет management-порт: /actuator/health и /actuator/prometheus без токена.
#
# Запуск из корня проекта:   bash scripts/smoke-b7-b8.sh
#
# Условия:
#   * account запущен с ТЕМ ЖЕ JWT_SECRET_KEY, что экспортирован в этом окне:
#       mvn -pl spring-boot-services/account org.springframework.boot:spring-boot-maven-plugin:3.2.2:run 2>&1 | tee /tmp/account.log
#   * контейнеры xyzbank-db и xyzbank-kafka запущены (docker start xyzbank-zookeeper xyzbank-db xyzbank-kafka);
#   * ядро собрано: mvn -q -DskipTests -pl common/bank-security-core install.
#
# Переменные (необязательные):
#   BASE  (http://localhost:8085/api/account)   MGMT (http://localhost:8185)
#   LOG   путь к логу account (например /tmp/account.log) — включает проверку STAFF_ACCESS в логе
#   NO_DOCKER=1  пропустить проверки outbox и Kafka
#
# Скрипт можно запускать повторно: счета и карты создаются с уникальными номерами.
set -u

BASE="${BASE:-http://localhost:8085/api/account}"
MGMT="${MGMT:-http://localhost:8185}"
LOG="${LOG:-}"
NO_DOCKER="${NO_DOCKER:-0}"
SELF=1001      # профиль, которому принадлежит токен USER
OTHER=1002     # чужой профиль
CORE=common/bank-security-core
WORK="${TMPDIR:-/tmp}/smoke-b7-b8.$$"
mkdir -p "$WORK"
trap 'rm -rf "$WORK"' EXIT

if [ -z "${JWT_SECRET_KEY:-}" ]; then
  echo "JWT_SECRET_KEY не задан. Экспортируйте тот же секрет, с которым запущен account." >&2
  exit 2
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT" || exit 2

# --- сервис жив? ----------------------------------------------------------------------------------------
code="$(curl -s -o /dev/null -w '%{http_code}' "$MGMT/actuator/health")"
if [ "$code" != "200" ]; then
  echo "account не отвечает на $MGMT/actuator/health (код: $code). Запустите сервис и повторите." >&2
  exit 2
fi

# --- classpath и токены ---------------------------------------------------------------------------------
if [ ! -d "$CORE/target/classes" ]; then
  echo "Нет $CORE/target/classes. Выполните: mvn -q -DskipTests -pl $CORE install" >&2
  exit 2
fi
CP_FILE="$CORE/target/smoke-cp.txt"
if [ ! -s "$CP_FILE" ]; then
  echo "Собираю classpath (один раз)..."
  if command -v cygpath >/dev/null 2>&1; then OUT="$(cygpath -m "$ROOT")/$CP_FILE"; else OUT="$ROOT/$CP_FILE"; fi
  mvn -q -pl "$CORE" dependency:build-classpath "-Dmdep.outputFile=$OUT" || {
    echo "Не удалось собрать classpath командой mvn dependency:build-classpath." >&2; exit 2; }
fi
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) SEP=';' ;; *) SEP=':' ;; esac
CP="$(tr -d '\r\n' < "$CP_FILE")${SEP}${CORE}/target/classes"

mint() {  # profileId -> вывод MintToken
  java -cp "$CP" scripts/MintToken.java "$1" 2>&1 | tr -d '\r'
}
tok() { printf '%s\n' "$1" | awk -v r="$2" '$1==r {print $2}'; }
T_SELF="$(mint "$SELF")"
T_OTHER="$(mint "$OTHER")"
ADMIN="$(tok "$T_SELF" ADMIN)"; OPERATOR="$(tok "$T_SELF" OPERATOR)"
USER_S="$(tok "$T_SELF" USER)"; USER_O="$(tok "$T_OTHER" USER)"
if [ -z "$ADMIN" ] || [ -z "$OPERATOR" ] || [ -z "$USER_S" ] || [ -z "$USER_O" ]; then
  echo "Не удалось получить токены. Вывод MintToken:" >&2
  echo "$T_SELF" >&2
  exit 2
fi

# --- помощники ------------------------------------------------------------------------------------------
PASS=0; FAIL=0; BODY=""; CODE=""
call() {  # метод путь токен [тело]  -> CODE, BODY
  local method="$1" path="$2" token="$3" body="${4:-}"
  local -a args=(-s -o "$WORK/body" -w '%{http_code}' -X "$method" "$BASE$path")
  [ -n "$token" ] && args+=(-H "Authorization: Bearer $token")
  [ -n "$body" ] && args+=(-H 'Content-Type: application/json' -d "$body")
  CODE="$(curl "${args[@]}")"
  BODY="$(cat "$WORK/body" 2>/dev/null | tr -d '\r')"
}
ok_code() {  # ожидаемый (200 | 2xx) фактический
  if [ "$1" = "2xx" ]; then case "$2" in 2??) return 0 ;; *) return 1 ;; esac; fi
  [ "$1" = "$2" ]
}
check() {  # описание ожидаемый метод путь токен [тело]
  local desc="$1" want="$2"; shift 2
  call "$@"
  if ok_code "$want" "$CODE"; then
    printf '  OK    %s -> %s\n' "$desc" "$CODE"; PASS=$((PASS + 1))
  else
    printf '  FAIL  %s -> ожидали %s, получили %s  %s\n' "$desc" "$want" "$CODE" "$(printf '%s' "$BODY" | cut -c1-160)"
    FAIL=$((FAIL + 1))
  fi
}
verdict() {  # описание условие(0=ок)
  if [ "$2" -eq 0 ]; then printf '  OK    %s\n' "$1"; PASS=$((PASS + 1)); else printf '  FAIL  %s\n' "$1"; FAIL=$((FAIL + 1)); fi
}
json_id() { printf '%s' "$1" | grep -oE '"id" *: *[0-9]+' | head -1 | grep -oE '[0-9]+$'; }
TAB="$(printf '\t')"

# --- счётчики аудита (D5) -------------------------------------------------------------------------------
HAVE_DOCKER=0
if [ "$NO_DOCKER" != "1" ] && command -v docker >/dev/null 2>&1 \
   && [ "$(docker inspect -f '{{.State.Running}}' xyzbank-db 2>/dev/null)" = "true" ] \
   && [ "$(docker inspect -f '{{.State.Running}}' xyzbank-kafka 2>/dev/null)" = "true" ]; then
  HAVE_DOCKER=1
fi
log_count() {
  if [ -n "$LOG" ] && [ -f "$LOG" ]; then grep -c "STAFF_ACCESS.*targetProfileId=$OTHER" "$LOG" || true; else echo "-"; fi
}
sql() { printf '%s\n' "$1" | MSYS_NO_PATHCONV=1 docker exec -i xyzbank-db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -t -A' 2>/dev/null | tr -d '\r '; }
outbox_count() {
  if [ "$HAVE_DOCKER" = 1 ]; then sql "SELECT count(*) FROM account.outbox_events WHERE topic='staff.access' AND partition_key='$OTHER';"; else echo "-"; fi
}
kafka_dump() {  # весь топик -> файл (ждёт ~10 с до таймаута)
  MSYS_NO_PATHCONV=1 docker exec xyzbank-kafka kafka-console-consumer --bootstrap-server localhost:9092 \
    --topic staff.access --from-beginning --timeout-ms 10000 --property print.key=true 2>/dev/null | tr -d '\r' > "$1"
}
kafka_count() {
  if [ "$HAVE_DOCKER" = 1 ]; then kafka_dump "$WORK/k.txt"; grep -c "^$OTHER$TAB" "$WORK/k.txt" || true; else echo "-"; fi
}
delta() {  # после до -> число или "-"
  case "$1$2" in *-*) echo "-" ;; *) echo $(( $1 - $2 )) ;; esac
}
expect_delta() {  # описание ожидаемое до после
  local d; d="$(delta "$4" "$3")"
  if [ "$d" = "-" ]; then printf '  --    %s: не проверялось\n' "$1"; return; fi
  verdict "$1: событий $d, ожидали $2" "$([ "$d" -eq "$2" ] && echo 0 || echo 1)"
}

# =============================================================================================================
echo "Смоук B7 + B8: $BASE  (USER = профиль $SELF, чужой профиль = $OTHER)"
echo "  аудит: лог=$([ -n "$LOG" ] && [ -f "$LOG" ] && echo "$LOG" || echo 'не задан (LOG=...)'), outbox/Kafka=$([ $HAVE_DOCKER = 1 ] && echo да || echo нет)"

# --- подготовка данных (ADMIN) --------------------------------------------------------------------------
echo
echo "== Подготовка данных (ADMIN открывает счета и карты) =="
STAMP="$(date +%s)"
uniq_num() { printf '%010d%010d' "$STAMP" "$(( (RANDOM * 32768 + RANDOM) % 10000000000 ))"; }
mk_account() {  # profileId
  local num bank
  num="$(uniq_num)"; bank="$(( STAMP * 10 + RANDOM % 10 ))$RANDOM"
  call POST "/api/v1/clients/$1/accounts" "$ADMIN" \
    "{\"accountNumber\":\"$num\",\"passportId\":$STAMP,\"bankDetailsId\":$bank,\"money\":1000.00}"
}
mk_account "$SELF";  ACC_S="$(json_id "$BODY")"; [ "$CODE" = 200 ] && [ -n "$ACC_S" ] || { echo "Не создан счёт клиента $SELF ($CODE): $BODY" >&2; exit 2; }
mk_account "$OTHER"; ACC_O="$(json_id "$BODY")"; [ "$CODE" = 200 ] && [ -n "$ACC_O" ] || { echo "Не создан счёт клиента $OTHER ($CODE): $BODY" >&2; exit 2; }
echo "  счёт клиента $SELF: id=$ACC_S;  счёт клиента $OTHER: id=$ACC_O"

EXPIRY="$(date -d '+2 years' +%Y-%m-%d 2>/dev/null || date -v+2y +%Y-%m-%d)"
card_body() { printf '{"accountId":%s,"cardholderName":"SMOKE TEST","cardType":"VISA","expiryDate":"%s","cvv":"123","dailyLimit":1000,"monthlyLimit":10000}' "$1" "$EXPIRY"; }
call POST /api/cards "$ADMIN" "$(card_body "$ACC_O")"; CARD_O="$(json_id "$BODY")"
[ "$CODE" = 201 ] && [ -n "$CARD_O" ] || { echo "Не создана карта чужого клиента ($CODE): $BODY" >&2; exit 2; }
echo "  карта клиента $OTHER: id=$CARD_O"

# --- B7: счета ------------------------------------------------------------------------------------------
echo
echo "== D4 · B7: счета =="
check "без токена: GET /accounts"                          401 GET  /api/v1/accounts ""
check "ADMIN: GET /accounts"                               200 GET  "/api/v1/accounts?page=0&size=5" "$ADMIN"
check "OPERATOR: GET /accounts"                            200 GET  "/api/v1/accounts?page=0&size=5" "$OPERATOR"
check "USER: GET /accounts (только персонал)"              403 GET  /api/v1/accounts "$USER_S"
check "ADMIN: GET /accounts?size=0 (границы)"              400 GET  "/api/v1/accounts?size=0" "$ADMIN"
check "USER: свои счета /clients/$SELF/accounts"           200 GET  /api/v1/clients/$SELF/accounts "$USER_S"
check "USER: чужие счета /clients/$OTHER/accounts"         403 GET  /api/v1/clients/$OTHER/accounts "$USER_S"
check "USER: свой счёт /accounts/$ACC_S"                   200 GET  /api/v1/accounts/$ACC_S "$USER_S"
check "USER: чужой счёт /accounts/$ACC_O (404, не 403)"    404 GET  /api/v1/accounts/$ACC_O "$USER_S"
check "OPERATOR: POST счёта (только ADMIN)"                403 POST /api/v1/clients/$SELF/accounts "$OPERATOR" '{"accountNumber":"12345678901234567890","passportId":1,"bankDetailsId":1,"money":1}'
check "USER: POST счёта (только ADMIN)"                    403 POST /api/v1/clients/$SELF/accounts "$USER_S" '{"accountNumber":"12345678901234567890","passportId":1,"bankDetailsId":1,"money":1}'
check "ADMIN: POST счёта с битым номером"                  400 POST /api/v1/clients/$SELF/accounts "$ADMIN" '{"accountNumber":"123","passportId":1,"bankDetailsId":1,"money":1}'

# --- B8: карты ------------------------------------------------------------------------------------------
echo
echo "== D4 · B8: карты =="
check "без токена: GET /cards/$CARD_O"                     401 GET  /api/cards/$CARD_O ""
check "USER: POST карты на чужой счёт"                     403 POST /api/cards "$USER_S" "$(card_body "$ACC_O")"
check "OPERATOR: POST карты (USER/ADMIN)"                  403 POST /api/cards "$OPERATOR" "$(card_body "$ACC_S")"
call POST /api/cards "$USER_S" "$(card_body "$ACC_S")"; CARD_S="$(json_id "$BODY")"
if [ "$CODE" = 201 ] && [ -n "$CARD_S" ]; then printf '  OK    USER: POST карты на свой счёт -> 201 (id=%s)\n' "$CARD_S"; PASS=$((PASS + 1))
else printf '  FAIL  USER: POST карты на свой счёт -> ожидали 201, получили %s  %s\n' "$CODE" "$(printf '%s' "$BODY" | cut -c1-160)"; FAIL=$((FAIL + 1)); CARD_S=0; fi
check "USER: своя карта /cards/$CARD_S"                    200 GET  /api/cards/$CARD_S "$USER_S"
check "USER: чужая карта /cards/$CARD_O (404)"             404 GET  /api/cards/$CARD_O "$USER_S"
check "USER: карты своего счёта /cards/account/$ACC_S"     200 GET  /api/cards/account/$ACC_S "$USER_S"
check "USER: карты чужого счёта /cards/account/$ACC_O"     403 GET  /api/cards/account/$ACC_O "$USER_S"
check "USER: свои карты /clients/$SELF/cards"              200 GET  /api/v1/clients/$SELF/cards "$USER_S"
check "USER: чужие карты /clients/$OTHER/cards"            403 GET  /api/v1/clients/$OTHER/cards "$USER_S"
check "USER: блок своей карты"                             200 PATCH /api/cards/$CARD_S/block "$USER_S"
check "USER: блок чужой карты (404)"                       404 PATCH /api/cards/$CARD_O/block "$USER_S"
check "USER: разблокировка (только персонал)"              403 PATCH /api/cards/$CARD_S/unblock "$USER_S"
check "OPERATOR: разблокировка карты"                      200 PATCH /api/cards/$CARD_S/unblock "$OPERATOR"
check "OPERATOR: блок чужой карты"                         200 PATCH /api/cards/$CARD_O/block "$OPERATOR"
check "ADMIN: разблокировка карты"                         200 PATCH /api/cards/$CARD_O/unblock "$ADMIN"
check "USER: лимит своей карты"                            200 PUT  /api/cards/$CARD_S/limit "$USER_S" '{"dailyLimit":500,"monthlyLimit":5000}'
check "USER: лимит чужой карты (404)"                      404 PUT  /api/cards/$CARD_O/limit "$USER_S" '{"dailyLimit":500,"monthlyLimit":5000}'
check "OPERATOR: лимит (USER/ADMIN)"                       403 PUT  /api/cards/$CARD_S/limit "$OPERATOR" '{"dailyLimit":500,"monthlyLimit":5000}'
check "ADMIN: лимит любой карты"                           200 PUT  /api/cards/$CARD_O/limit "$ADMIN" '{"dailyLimit":500,"monthlyLimit":5000}'
check "USER: DELETE карты (только ADMIN)"                  403 DELETE /api/cards/$CARD_S "$USER_S"
check "OPERATOR: DELETE карты (только ADMIN)"              403 DELETE /api/cards/$CARD_S "$OPERATOR"
check "ADMIN: DELETE своей тестовой карты"                 204 DELETE /api/cards/$CARD_S "$ADMIN"
check "ADMIN: /api/cards/number/... удалён"                404 GET  /api/cards/number/4111111111111111 "$ADMIN"

# --- D5: действия персонала, которые ДОЛЖНЫ аудироваться -----------------------------------------------
echo
echo "== D5 · аудит: действия персонала над данными клиента $OTHER (ждём 7 событий) =="
sleep 4   # дать реле отправить прежние события, чтобы они не попали в дельту
L0="$(log_count)"; O0="$(outbox_count)"; K0="$(kafka_count)"
check "OPERATOR: /clients/$OTHER/accounts"                 200 GET /api/v1/clients/$OTHER/accounts "$OPERATOR"
check "ADMIN:    /clients/$OTHER/accounts"                 200 GET /api/v1/clients/$OTHER/accounts "$ADMIN"
check "OPERATOR: /accounts/$ACC_O"                         200 GET /api/v1/accounts/$ACC_O "$OPERATOR"
check "ADMIN:    /accounts/$ACC_O"                         200 GET /api/v1/accounts/$ACC_O "$ADMIN"
check "OPERATOR: /clients/$OTHER/cards"                    200 GET /api/v1/clients/$OTHER/cards "$OPERATOR"
check "OPERATOR: /cards/$CARD_O"                           200 GET /api/cards/$CARD_O "$OPERATOR"
check "OPERATOR: /cards/account/$ACC_O"                    200 GET /api/cards/account/$ACC_O "$OPERATOR"
sleep 4   # реле outbox отправляет события раз в ~0,5 с
L1="$(log_count)"; O1="$(outbox_count)"; K1="$(kafka_count)"
expect_delta "лог STAFF_ACCESS"          7 "$L0" "$L1"
expect_delta "outbox (staff.access)"     7 "$O0" "$O1"
expect_delta "топик staff.access"        7 "$K0" "$K1"

# --- D5: действия, которые аудита давать НЕ должны ------------------------------------------------------
echo
echo "== D5 · аудит: действия без события (ждём 0) =="
check "USER: свои счета"                                   200 GET /api/v1/clients/$SELF/accounts "$USER_S"
check "USER: свой счёт"                                    200 GET /api/v1/accounts/$ACC_S "$USER_S"
check "USER: чужие счета (403)"                            403 GET /api/v1/clients/$OTHER/accounts "$USER_S"
check "USER: чужая карта (404)"                            404 GET /api/cards/$CARD_O "$USER_S"
check "ADMIN: общий список /accounts"                      200 GET "/api/v1/accounts?page=0&size=5" "$ADMIN"
check "OPERATOR: общий список /accounts"                   200 GET "/api/v1/accounts?page=0&size=5" "$OPERATOR"
check "OPERATOR: POST счёта (403)"                         403 POST /api/v1/clients/$OTHER/accounts "$OPERATOR" '{"accountNumber":"12345678901234567890","passportId":1,"bankDetailsId":1,"money":1}'
check "без токена: чужие счета (401)"                      401 GET /api/v1/clients/$OTHER/accounts ""
sleep 4
L2="$(log_count)"; O2="$(outbox_count)"; K2="$(kafka_count)"
expect_delta "лог STAFF_ACCESS"          0 "$L1" "$L2"
expect_delta "outbox (staff.access)"     0 "$O1" "$O2"
expect_delta "топик staff.access"        0 "$K1" "$K2"

# --- D5: утечки и топик ---------------------------------------------------------------------------------
echo
echo "== D5 · содержимое событий и топик =="
if [ "$HAVE_DOCKER" = 1 ]; then
  leak_ob="$(sql "SELECT count(*) FROM account.outbox_events WHERE topic='staff.access' AND (payload LIKE '%eyJ%' OR payload ILIKE '%bearer%' OR payload ILIKE '%accountNumber%');")"
  verdict "outbox: в payload нет токенов и номеров счетов (найдено: $leak_ob)" "$([ "${leak_ob:-1}" = 0 ] && echo 0 || echo 1)"
  leak_k="$(grep -c -i 'eyJ\|bearer\|accountNumber' "$WORK/k.txt" || true)"
  verdict "топик: в сообщениях нет токенов и номеров счетов (найдено: $leak_k)" "$([ "${leak_k:-1}" = 0 ] && echo 0 || echo 1)"
  topics="$(MSYS_NO_PATHCONV=1 docker exec xyzbank-kafka kafka-topics --bootstrap-server localhost:9092 --list 2>/dev/null | tr -d '\r')"
  if printf '%s\n' "$topics" | grep -qx 'staff.access'; then
    echo "  --    топик staff.access существует (находка №61: создан брокером автоматически или заранее)"
  else
    verdict "топик staff.access существует" 1
  fi
  echo "  --    пример последнего сообщения:"
  grep "^$OTHER$TAB" "$WORK/k.txt" | tail -1 | cut -c1-240 | sed 's/^/        /'
else
  echo "  --    пропущено: нет docker или контейнеров xyzbank-db / xyzbank-kafka (или NO_DOCKER=1)"
fi

# --- D6: management-порт --------------------------------------------------------------------------------
echo
echo "== D6 · management-порт $MGMT без токена =="
for p in /actuator/health /actuator/prometheus; do
  c="$(curl -s -o /dev/null -w '%{http_code}' "$MGMT$p")"
  verdict "GET $p -> $c (ждём 200)" "$([ "$c" = 200 ] && echo 0 || echo 1)"
done
echo "  --    если здесь 401 — не обходить, записать находку (SPEC §11, D6)"

echo
echo "Итого: OK=$PASS, FAIL=$FAIL"
[ "$FAIL" -eq 0 ]