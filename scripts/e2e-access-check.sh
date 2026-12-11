#!/usr/bin/env bash
# =====================================================================================================
# XYZ-Bank · B13 · сквозная приёмка модели доступа (SPEC §2) на НАСТОЯЩИХ запущенных сервисах.
#
# Что делает (только HTTP; токены выдаёт только authorization, TestTokens и MintToken не используются):
#   1. проверяет, что все 8 сервисов отвечают, и что есть способ проверить аудит staff.access;
#   2. ADMIN (bootstrap) входит и создаёт OPERATOR'а (POST /api/v1/admin/users), OPERATOR входит;
#   3. клиенты A и B регистрируются (email уникальны на запуск) и ждут, пока профиль появится
#      (auth.user.registered -> profile-service -> profile.created -> ACTIVE): вход опрашивается до 200;
#   4. ADMIN открывает по счёту A и B, A и B создают по платежу;
#   5. выполняет таблицу проверок (design B13, решение 7) и печатает её по мере выполнения;
#   6. последней проверяет, что чтение данных клиента B персоналом оставило записи STAFF_ACCESS.
# Падает на ПЕРВОМ несовпадении: таблица напечатана до этой строки включительно, дальше строки не выполняются.
#
# Запуск из корня проекта (окно, где экспортированы переменные; сервисы уже запущены):
#   export BOOTSTRAP_ADMIN_EMAIL=...  BOOTSTRAP_ADMIN_PASSWORD=...   # те же, с которыми запущен authorization
#   bash scripts/e2e-access-check.sh 2>&1 | tee e2e-access-check.log
#
# Переменные окружения:
#   BOOTSTRAP_ADMIN_EMAIL, BOOTSTRAP_ADMIN_PASSWORD   обязательны, значений по умолчанию нет
#   AUTH_URL        http://localhost:8087/api/authorization     (context-path /api/authorization)
#   ACCOUNT_URL     http://localhost:8085/api/account           (context-path /api/account)
#   PAYMENT_URL     http://localhost:8079
#   PROFILE_URL     http://localhost:8094
#   NOTIFY_URL      http://localhost:8082
#   REPORT_URL      http://localhost:8083
#   HISTORY_URL     http://localhost:8084
#   PUBLICINFO_URL  http://localhost:8095
#   LOG             путь к логу account (например /tmp/account.log): строки STAFF_ACCESS ... targetProfileId=<B>
#   KAFKA_CONTAINER имя контейнера Kafka (по умолчанию xyzbank-kafka): топик staff.access читается через docker exec
#   WAIT_PROFILE_SEC  сколько секунд ждать профиль после регистрации (по умолчанию 60)
#   CURL_MAX_TIME     таймаут одного запроса, секунды (по умолчанию 30)
#   Для проверки staff.access нужен LOG и/или запущенный контейнер Kafka; без обоих скрипт не стартует.
#
# Коды возврата:  0 — все строки совпали;  1 — несовпадение в строке таблицы;
#                 2 — предусловия (переменные, jq/curl, сервис не отвечает, нечем проверить staff.access);
#                 3 — не удалось подготовить данные (вход, регистрация, профиль, счёт, платёж).
#
# Токены, пароли и хэши не печатаются; тело ответа при ошибке печатается усечённым и с вырезанными JWT.
# Скрипт можно запускать повторно: email, телефоны, номера счетов и платежей уникальны на запуск
# (тестовые учётки A, B и OPERATOR остаются в БД — на стенде это нормально).
# =====================================================================================================
set -u

case "${1:-}" in
  -h|--help) sed -n '2,42p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
esac

AUTH_URL="${AUTH_URL:-http://localhost:8087/api/authorization}"; AUTH_URL="${AUTH_URL%/}"
ACCOUNT_URL="${ACCOUNT_URL:-http://localhost:8085/api/account}"; ACCOUNT_URL="${ACCOUNT_URL%/}"
PAYMENT_URL="${PAYMENT_URL:-http://localhost:8079}"; PAYMENT_URL="${PAYMENT_URL%/}"
PROFILE_URL="${PROFILE_URL:-http://localhost:8094}"; PROFILE_URL="${PROFILE_URL%/}"
NOTIFY_URL="${NOTIFY_URL:-http://localhost:8082}"; NOTIFY_URL="${NOTIFY_URL%/}"
REPORT_URL="${REPORT_URL:-http://localhost:8083}"; REPORT_URL="${REPORT_URL%/}"
HISTORY_URL="${HISTORY_URL:-http://localhost:8084}"; HISTORY_URL="${HISTORY_URL%/}"
PUBLICINFO_URL="${PUBLICINFO_URL:-http://localhost:8095}"; PUBLICINFO_URL="${PUBLICINFO_URL%/}"
LOG="${LOG:-}"
KAFKA_CONTAINER="${KAFKA_CONTAINER:-xyzbank-kafka}"
WAIT_PROFILE_SEC="${WAIT_PROFILE_SEC:-60}"
CURL_MAX_TIME="${CURL_MAX_TIME:-30}"
ADMIN_EMAIL="${BOOTSTRAP_ADMIN_EMAIL:-}"
ADMIN_PASSWORD="${BOOTSTRAP_ADMIN_PASSWORD:-}"

die() {  # код сообщение...
  local c="$1"; shift
  printf '%s\n' "$*" >&2
  exit "$c"
}

# --- предусловия: инструменты и переменные --------------------------------------------------------------
for tool in curl jq; do
  command -v "$tool" >/dev/null 2>&1 || die 2 "Не найден '$tool'. Нужны bash + curl + jq.
  Windows (Git Bash): скачайте jq-windows-amd64.exe с https://jqlang.github.io/jq/download/, переименуйте в jq.exe
  и положите в C:\\Program Files\\Git\\usr\\bin (или установите: winget install jqlang.jq), затем откройте новое окно."
done
[ -n "$ADMIN_EMAIL" ] && [ -n "$ADMIN_PASSWORD" ] || die 2 \
  "Не заданы BOOTSTRAP_ADMIN_EMAIL и/или BOOTSTRAP_ADMIN_PASSWORD (значений по умолчанию нет).
  Экспортируйте те же значения, с которыми запущен authorization: он создаёт первого администратора только при старте."
case "$ADMIN_PASSWORD$ADMIN_EMAIL" in
  *$'\r'*) echo "ВНИМАНИЕ: в BOOTSTRAP_ADMIN_* есть символ возврата каретки — вероятно, .env сохранён с переводами строк CRLF." >&2 ;;
esac

WORK="$(mktemp -d 2>/dev/null || mktemp -d -t e2e)" || die 2 "Не удалось создать временную папку."
trap 'rm -rf "$WORK"' EXIT
RESP="$WORK/resp.json"

# --- помощники ------------------------------------------------------------------------------------------
jqr() { jq -r "$@" 2>/dev/null | tr -d '\r'; }   # jq.exe под Windows может добавлять \r к строкам
scrub() {  # вырезает из печатаемого текста JWT, bcrypt-хэши и длинные числа (номера карт и счетов)
  # shellcheck disable=SC2016  # $ в шаблоне sed — литерал регулярного выражения, не переменная
  tr -d '\r' | sed -E -e 's/eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]*/<jwt>/g' \
                      -e 's/\$2[aby]\$[0-9]{2}\$[A-Za-z0-9.\/]{20,}/<hash>/g' \
                      -e 's/[0-9]{12,}/<digits>/g'
}
snippet() { head -c 240 "$RESP" 2>/dev/null | scrub | tr '\n' ' '; }

CODE=""
http() {  # метод url [токен] [тело]  ->  CODE, тело ответа в $RESP
  local method="$1" url="$2" token="${3:-}" body="${4:-}"
  local -a args=(-s -S --connect-timeout 5 --max-time "$CURL_MAX_TIME" -o "$RESP" -w '%{http_code}' -X "$method" "$url")
  [ -n "$token" ] && args+=(-H "Authorization: Bearer $token")
  [ -n "$body" ] && args+=(-H 'Content-Type: application/json' --data-binary "$body")
  : > "$RESP"
  CODE="$(curl "${args[@]}" 2>"$WORK/curl.err")"
  [ -n "$CODE" ] || CODE=000
}

jwt_claim() {  # токен claim -> значение (payload разбирается без проверки подписи; токен не печатается)
  local p pad
  p="$(printf '%s' "$1" | cut -d. -f2 | tr '_-' '/+')"
  pad=$(( (4 - ${#p} % 4) % 4 ))
  while [ "$pad" -gt 0 ]; do p="${p}="; pad=$((pad - 1)); done
  printf '%s' "$p" | { base64 -d 2>/dev/null || base64 -D 2>/dev/null; } | jq -r --arg c "$2" '.[$c] // empty' 2>/dev/null | tr -d '\r'
}

# Уникальные значения: STAMP — секунды, RND — случайное число, SEQ — счётчик (растёт в основном процессе).
STAMP="$(date +%s)"
RND=$(( RANDOM * 32768 + RANDOM ))
SEQ=0
num20() { printf '%s%05d%05d' "$STAMP" "$(( RND % 100000 ))" "$SEQ"; }     # ровно 20 цифр

# --- тела запросов (по DTO сервисов; значения уникальны на запуск) -------------------------------------
body_login()    { jq -n --arg e "$1" --arg p "$2" '{email:$e,password:$p}' | tr -d '\r'; }
body_register() { jq -n --arg e "$1" --arg p "$2" --arg n "$3" --arg t "$4" \
                    '{email:$e,password:$p,fullName:$n,phoneNumber:$t}' | tr -d '\r'; }
body_staff()    { jq -n --arg e "e2e-staff-${STAMP}-${RND}-${SEQ}@example.com" --arg p "E2eStaff1@${STAMP}" \
                    '{email:$e,password:$p,fullName:"E2E Staff",role:"OPERATOR"}' | tr -d '\r'; }
# accountNumber и bankDetailsId обязаны быть уникальны в БД (AccountValidatorImpl), поэтому в них входят время, случайное число и счётчик
body_account()  { jq -n --arg n "$(num20)" --argjson pid "$(( STAMP * 100000 + (RND % 1000) * 100 + SEQ ))" \
                    --argjson bid "$(( STAMP * 100000 + (RND % 1000) * 100 + SEQ + 50000 ))" \
                    '{accountNumber:$n,passportId:$pid,bankDetailsId:$bid,money:1000.00}' | tr -d '\r'; }
body_payment()  { jq -n --arg r "$(num20)" '{recipientAccount:$r,amount:10.50,currency:"RUB",description:"e2e access check"}' | tr -d '\r'; }
body_profile()  { printf '%s' '{"nameOnCard":"E2E ACCESS CHECK"}'; }
body_push()     { jq -n --arg c "$1" --arg t "e2e-push-${STAMP}-${RND}" '{clientId:$c,pushToken:$t,deviceType:"android"}' | tr -d '\r'; }

# --- 1. предусловия: сервисы отвечают, есть чем проверить staff.access ----------------------------------
echo "XYZ-Bank · B13 · сквозная приёмка доступа"
echo "  authorization=$AUTH_URL  account=$ACCOUNT_URL  payment=$PAYMENT_URL  profile=$PROFILE_URL"
echo "  notification=$NOTIFY_URL  report=$REPORT_URL  history=$HISTORY_URL  public-info=$PUBLICINFO_URL"

echo
echo "== Предусловия: сервисы отвечают (любой HTTP-код, кроме отсутствия ответа) =="
down=0; down_auth=0
probe() {  # имя url путь
  http GET "$2$3"
  if [ "$CODE" = 000 ]; then
    [ "$1" = authorization ] && down_auth=1
    printf '  НЕТ ОТВЕТА  %-13s %s  (%s)\n' "$1" "$2" "$(head -c 120 "$WORK/curl.err" 2>/dev/null | tr -d '\r\n')"
    down=1
  else
    printf '  OK          %-13s %s  (код %s)\n' "$1" "$2" "$CODE"
  fi
}
probe authorization "$AUTH_URL"       /api/v1/auth/me
probe account       "$ACCOUNT_URL"    /api/v1/accounts
probe payment-api   "$PAYMENT_URL"    /api/v1/payments
probe profile       "$PROFILE_URL"    /api/profiles
probe notification  "$NOTIFY_URL"     /api/v1/notifications/0
probe report        "$REPORT_URL"     /api/v1/reports/bank/summary/day
probe history       "$HISTORY_URL"    /api/history/recent
probe public-info   "$PUBLICINFO_URL" /api/public-info/branches
[ "$down" = 0 ] || die 2 "Не все сервисы отвечают. Запустите их по docs/E2E.md (раздел «Порядок запуска») и повторите.$([ "$down_auth" = 1 ] && printf '\n  authorization: чаще всего он запущен без профиля local (профиль задаёт порт 8087 и context-path /api/authorization).')"

HAVE_LOG=0; HAVE_TOPIC=0
if [ -n "$LOG" ]; then
  [ -r "$LOG" ] || die 2 "LOG=$LOG: файл не найден или не читается. Укажите путь к логу account (см. docs/E2E.md)."
  HAVE_LOG=1
fi
if command -v docker >/dev/null 2>&1 \
   && [ "$(docker inspect -f '{{.State.Running}}' "$KAFKA_CONTAINER" 2>/dev/null | tr -d '\r')" = "true" ]; then
  HAVE_TOPIC=1
fi
if [ "$HAVE_LOG" = 0 ] && [ "$HAVE_TOPIC" = 0 ]; then
  die 2 "не удалось проверить staff.access: нет ни лога (LOG=<лог account>), ни запущенного контейнера Kafka ($KAFKA_CONTAINER).
  Строка 28 таблицы не пропускается. Запустите account с выводом в файл (| tee /tmp/account.log) и задайте LOG, либо поднимите Kafka из docker-compose."
fi
echo "  staff.access проверяется: лог account=$([ $HAVE_LOG = 1 ] && echo "да ($LOG)" || echo нет), топик Kafka=$([ $HAVE_TOPIC = 1 ] && echo "да ($KAFKA_CONTAINER)" || echo нет)"

# --- 2. подготовка данных -------------------------------------------------------------------------------
setup_fail() {  # сообщение
  echo >&2
  echo "ОШИБКА ПОДГОТОВКИ: $1" >&2
  echo "  последний ответ: код $CODE  code=$(jqr '.code // empty' "$RESP")  тело: $(snippet)" >&2
  exit 3
}

LOGIN_CODE=""; LOGIN_TOKEN=""; LOGIN_PROFILE=""; LOGIN_ROLES=""; LOGIN_ERR=""
do_login() {  # email пароль  ->  LOGIN_*
  http POST "$AUTH_URL/api/v1/auth/login" "" "$(body_login "$1" "$2")"
  LOGIN_CODE="$CODE"; LOGIN_TOKEN=""; LOGIN_PROFILE=""; LOGIN_ROLES=""; LOGIN_ERR=""
  if [ "$CODE" = 200 ]; then
    LOGIN_TOKEN="$(jqr '.accessToken // empty' "$RESP")"
    LOGIN_PROFILE="$(jqr '.user.profileId // empty' "$RESP")"
    LOGIN_ROLES="$(jqr '(.user.roles // []) | join(",")' "$RESP")"
  else
    LOGIN_ERR="$(jqr '.code // empty' "$RESP")"
  fi
}

echo
echo "== Подготовка =="
do_login "$ADMIN_EMAIL" "$ADMIN_PASSWORD"
[ "$LOGIN_CODE" = 200 ] && [ -n "$LOGIN_TOKEN" ] || setup_fail "вход bootstrap-администратора не удался (код $LOGIN_CODE $LOGIN_ERR).
  401 INVALID_CREDENTIALS: BOOTSTRAP_ADMIN_* в этом окне не совпадают с теми, с которыми authorization создал админа
  (админ создаётся один раз при старте, если в БД нет ни одного ADMIN; сменить пароль можно только через БД или чистый стенд)."
T_AD="$LOGIN_TOKEN"
echo "  ADMIN входит (роли: $LOGIN_ROLES)"

SEQ=$((SEQ + 1))
OP_EMAIL="e2e-operator-${STAMP}-${RND}@example.com"; OP_PASSWORD="E2eOper1@${STAMP}"
http POST "$AUTH_URL/api/v1/admin/users" "$T_AD" \
  "$(jq -n --arg e "$OP_EMAIL" --arg p "$OP_PASSWORD" '{email:$e,password:$p,fullName:"E2E Operator",role:"OPERATOR"}' | tr -d '\r')"
case "$CODE" in 200|201) ;; *) setup_fail "ADMIN не создал OPERATOR'а (ждали 201; строгая проверка кода — строка 25 таблицы)" ;; esac
do_login "$OP_EMAIL" "$OP_PASSWORD"
[ "$LOGIN_CODE" = 200 ] && [ -n "$LOGIN_TOKEN" ] || setup_fail "созданный OPERATOR не может войти (код $LOGIN_CODE $LOGIN_ERR)"
T_OP="$LOGIN_TOKEN"
echo "  OPERATOR создан и входит (роли: $LOGIN_ROLES)"

A_EMAIL="e2e-a-${STAMP}-${RND}@example.com"; A_PASSWORD="E2ePassA1@${STAMP}"
B_EMAIL="e2e-b-${STAMP}-${RND}@example.com"; B_PASSWORD="E2ePassB1@${STAMP}"
A_PHONE="+7900$(printf '%07d' "$(( RND % 10000000 ))")"; B_PHONE="+7901$(printf '%07d' "$(( RND % 10000000 ))")"
http POST "$AUTH_URL/api/v1/auth/register" "" "$(body_register "$A_EMAIL" "$A_PASSWORD" "E2E Client A" "$A_PHONE")"
[ "$CODE" = 201 ] || setup_fail "регистрация клиента A не удалась (ждали 201)"
http POST "$AUTH_URL/api/v1/auth/register" "" "$(body_register "$B_EMAIL" "$B_PASSWORD" "E2E Client B" "$B_PHONE")"
[ "$CODE" = 201 ] || setup_fail "регистрация клиента B не удалась (ждали 201)"
echo "  клиенты A и B зарегистрированы; жду профили (до $WAIT_PROFILE_SEC с на каждого)"

wait_login() {  # метка email пароль  ->  LOGIN_*; 409 PROFILE_PENDING — ждём, остальное — стоп
  local label="$1" deadline last="" waited=0
  deadline=$(( $(date +%s) + WAIT_PROFILE_SEC ))
  while :; do
    do_login "$2" "$3"
    [ "$LOGIN_CODE" = 200 ] && { printf '  клиент %s: вход 200 через ~%s с\n' "$label" "$waited"; return 0; }
    last="код $LOGIN_CODE $LOGIN_ERR"
    case "$LOGIN_CODE" in
      409) [ "$LOGIN_ERR" = PROFILE_PENDING ] \
             || setup_fail "вход клиента $label вернул $last (ждали 409 PROFILE_PENDING, затем 200)." ;;   # профиль ещё создаётся
      000|500|502|503|504) ;;                                    # сервис моргнул — пробуем дальше до дедлайна
      *) setup_fail "вход клиента $label вернул $last (ждали 409 PROFILE_PENDING, затем 200). Профиль не появится." ;;
    esac
    [ "$(date +%s)" -lt "$deadline" ] || break
    sleep 2; waited=$((waited + 2))
  done
  setup_fail "за $WAIT_PROFILE_SEC с вход клиента $label так и не вернул 200 (последний ответ: $last).
  Профиль не появился: проверьте лог profile-service (RegistrationConsumer), топики auth.user.registered и profile.created,
  лог authorization (ProfileCreatedListener); статус учётки остаётся PENDING_PROFILE."
}

wait_login A "$A_EMAIL" "$A_PASSWORD"; T_A="$LOGIN_TOKEN"; PA="$LOGIN_PROFILE"
wait_login B "$B_EMAIL" "$B_PASSWORD"; T_B="$LOGIN_TOKEN"; PB="$LOGIN_PROFILE"

resolve_profile() {  # метка токен профиль_из_входа -> печатает profileId (из входа, /me или claim токена)
  local pid="$3"
  if ! [[ "$pid" =~ ^[0-9]+$ ]]; then
    http GET "$AUTH_URL/api/v1/auth/me" "$2"; pid="$(jqr '.profileId // empty' "$RESP")"
  fi
  if ! [[ "$pid" =~ ^[0-9]+$ ]]; then pid="$(jwt_claim "$2" profileId)"; fi
  [[ "$pid" =~ ^[0-9]+$ ]] || return 1
  printf '%s' "$pid"
}
PA="$(resolve_profile A "$T_A" "$PA")" || setup_fail "не удалось определить profileId клиента A (ни из входа, ни из /me, ни из токена)"
PB="$(resolve_profile B "$T_B" "$PB")" || setup_fail "не удалось определить profileId клиента B"
[ "$PA" != "$PB" ] || setup_fail "у клиентов A и B одинаковый profileId=$PA"
echo "  profileId: A=$PA, B=$PB"

SEQ=$((SEQ + 1)); http POST "$ACCOUNT_URL/api/v1/clients/$PA/accounts" "$T_AD" "$(body_account)"
[ "$CODE" = 200 ] || setup_fail "ADMIN не открыл счёт клиенту A (ждали 200)"
SEQ=$((SEQ + 1)); http POST "$ACCOUNT_URL/api/v1/clients/$PB/accounts" "$T_AD" "$(body_account)"
[ "$CODE" = 200 ] || setup_fail "ADMIN не открыл счёт клиенту B (ждали 200)"
echo "  ADMIN открыл по счёту A и B"

SEQ=$((SEQ + 1)); http POST "$PAYMENT_URL/api/v1/payments" "$T_A" "$(body_payment)"
[ "$CODE" = 200 ] || setup_fail "клиент A не создал платёж (ждали 200)"
SEQ=$((SEQ + 1)); http POST "$PAYMENT_URL/api/v1/payments" "$T_B" "$(body_payment)"
[ "$CODE" = 200 ] || setup_fail "клиент B не создал платёж (ждали 200)"
echo "  A и B создали по платежу"

# --- 3. аудит staff.access: счётчики «до» ---------------------------------------------------------------
TAB="$(printf '\t')"
count_log() { grep -cE "STAFF_ACCESS.*targetProfileId=${PB}([^0-9]|\$)" "$LOG" 2>/dev/null | tr -d '\r\n '; }
count_topic() {  # весь топик -> файл; считаем записи с ключом = profileId клиента B
  MSYS_NO_PATHCONV=1 docker exec "$KAFKA_CONTAINER" kafka-console-consumer --bootstrap-server localhost:9092 \
    --topic staff.access --from-beginning --timeout-ms 8000 --property print.key=true 2>/dev/null | tr -d '\r' > "$WORK/staff-topic.txt"
  grep -c "^${PB}${TAB}" "$WORK/staff-topic.txt" | tr -d '\r\n '
}
LOG0=0; TOP0=0
sleep 3   # дать реле outbox отправить прежние события
[ "$HAVE_LOG" = 1 ] && LOG0="$(count_log)"; LOG0="${LOG0:-0}"
[ "$HAVE_TOPIC" = 1 ] && TOP0="$(count_topic)"; TOP0="${TOP0:-0}"

# --- 4. таблица проверок --------------------------------------------------------------------------------
# № | сервис | метод | путь ({PA}, {PB} подставляются) | кто (- без токена, A, B, OP, AD) | ожидание | тело
# Строка 28 (staff.access) — последняя: ей нужно время на доставку событий.
# Расхождения с таблицей SPEC §8 B13 (подробности — docs/E2E.md и «Итог» B13):
#   · пути настоящие (с /api/v1/..., context-path у authorization и account), а не сокращённые;
#   · POST /api/v1/admin/users для ADMIN — 201 (AdminUserController), а не 200;
#   · строки 29–41 — добавлены после B11 и B12; строка 41 — /q/health/live (общий /q/health проверяет БД и реплику);
#   · строка 33 — только OPERATOR (ADMIN на push-токен сейчас допускается, Q14); строка 39 — только USER (OPERATOR
#     на мутации public-info сейчас допускается, Q13): эти две проверки добавить, когда владелец ответит.
ROWS='
1|account|GET|/api/v1/clients/{PA}/accounts|-|401|
2|payment|GET|/api/v1/payments|-|401|
3|profile|GET|/api/profiles/{PA}|-|401|
4|notify|GET|/api/v1/notifications/{PA}|-|401|
5|report|GET|/api/v1/reports/bank/summary/day|-|401|
6|history|GET|/api/history/recent|-|401|
7|auth|POST|/api/v1/admin/users|-|401|staff
8|account|GET|/api/v1/clients/{PA}/accounts|A|200|
9|account|GET|/api/v1/clients/{PB}/accounts|A|403|
10|account|GET|/api/v1/clients/{PB}/accounts|OP|200|
11|payment|GET|/api/v1/clients/{PB}/payments|A|403|
12|payment|GET|/api/v1/clients/{PB}/payments|OP|200|
12|payment|GET|/api/v1/clients/{PB}/payments|AD|200|
13|payment|GET|/api/v1/payments|A|403|
14|payment|GET|/api/v1/payments|OP|200|
15|payment|POST|/api/v1/payments|OP|403|payment
16|profile|GET|/api/profiles/{PB}|A|403|
17|profile|GET|/api/profiles/{PB}|OP|200|
18|profile|PUT|/api/profiles/{PB}|OP|403|profile
19|notify|GET|/api/v1/notifications/{PB}|A|403|
20|report|GET|/api/v1/reports/bank/summary/day|A|403|
21|report|GET|/api/v1/reports/bank/summary/day|OP|200|
22|history|GET|/api/history/recent|A|403|
23|history|GET|/api/history/recent|OP|200|
24|auth|POST|/api/v1/admin/users|OP|403|staff
25|auth|POST|/api/v1/admin/users|AD|201|staff
26|pubinfo|GET|/api/public-info/branches|-|200|
27|pubinfo|DELETE|/api/public-info/branches/1|-|401|
29|notify|GET|/api/v1/notifications/{PA}|A|200|
30|notify|GET|/api/v1/notifications/{PB}|OP|200|
31|notify|POST|/api/v1/push/register|A|200|push_own
32|notify|POST|/api/v1/push/register|A|403|push_foreign
33|notify|POST|/api/v1/push/register|OP|403|push_own
34|report|GET|/api/v1/reports/client/{PA}/summary/day|A|200|
35|report|GET|/api/v1/reports/client/{PB}/summary/day|A|403|
36|report|GET|/api/v1/reports/client/{PB}/summary/day|OP|200|
37|report|GET|/api/v1/reports/bank/summary/day|AD|200|
38|history|GET|/api/history/recent|AD|200|
39|pubinfo|DELETE|/api/public-info/branches/1|A|403|
40|pubinfo|GET|/api/public-info/audits|-|401|
40|pubinfo|GET|/api/public-info/audits|A|403|
40|pubinfo|GET|/api/public-info/audits|OP|200|
41|pubinfo|GET|/q/health/live|-|200|
41|report|GET|/q/health/live|-|200|
28|staff|AUDIT|STAFF_ACCESS targetProfileId={PB}|OP|>=1|
'
TOTAL="$(printf '%s\n' "$ROWS" | grep -c '[0-9]|')"
PASS=0; WARN=0; DONE=0

base_of() {
  case "$1" in
    auth) echo "$AUTH_URL" ;;       account) echo "$ACCOUNT_URL" ;;   payment) echo "$PAYMENT_URL" ;;
    profile) echo "$PROFILE_URL" ;; notify) echo "$NOTIFY_URL" ;;     report) echo "$REPORT_URL" ;;
    history) echo "$HISTORY_URL" ;; pubinfo) echo "$PUBLICINFO_URL" ;;
  esac
}

ROW_FMT=' %-4s %-8s %-50s %-4s %-5s %-6s %s\n'
# shellcheck disable=SC2059  # формат колонок общий для шапки и строк, поэтому лежит в переменной
print_row() { printf "$ROW_FMT" "$@"; }

finish() {  # код
  echo
  if [ "$1" -eq 0 ]; then
    echo "ИТОГ: OK — совпали все проверки: $PASS из $TOTAL (строки таблицы №1–41; предупреждений: $WARN). Код возврата 0."
  else
    local rest=""; [ "$DONE" -lt "$TOTAL" ] && rest="; остальные не выполнялись"
    echo "ИТОГ: прогон остановлен на первом несовпадении — выполнено проверок $DONE из $TOTAL, совпало $PASS$rest. Код возврата 1."
  fi
  exit "$1"
}

fail_row() {  # детали-сообщение
  echo "       └─ $1"
  finish 1
}

run_row() {  # № сервис метод путь кто ожидание тело
  local num="$1" svc="$2" method="$3" tmpl="$4" who="$5" want="$6" bodykey="$7"
  local rpath="$tmpl" token="" body="" url got_code expect_name="" res="OK" note=""
  SEQ=$((SEQ + 1))
  rpath="${rpath//\{PA\}/$PA}"; rpath="${rpath//\{PB\}/$PB}"
  case "$who" in A) token="$T_A" ;; B) token="$T_B" ;; OP) token="$T_OP" ;; AD) token="$T_AD" ;; esac
  case "$bodykey" in
    payment) body="$(body_payment)" ;;      staff) body="$(body_staff)" ;;       profile) body="$(body_profile)" ;;
    push_own) body="$(body_push "$PA")" ;;  push_foreign) body="$(body_push "$PB")" ;;
  esac
  url="$(base_of "$svc")$rpath"
  http "$method" "$url" "$token" "$body"
  got_code="$CODE"
  DONE=$((DONE + 1))
  if [ "$got_code" != "$want" ]; then
    print_row "$num" "$svc" "$method $tmpl" "$who" "$want" "$got_code" "FAIL"
    fail_row "ответ: code=$(jqr '.code // empty' "$RESP")  тело: $(snippet)"
  fi
  case "$want" in 401) expect_name=UNAUTHORIZED ;; 403) expect_name=ACCESS_DENIED ;; esac
  if [ -n "$expect_name" ]; then
    local got_name; got_name="$(jqr '.code // empty' "$RESP")"
    if [ -z "$got_name" ]; then res="OK*"; note="(в теле нет code)"; WARN=$((WARN + 1))
    elif [ "$got_name" != "$expect_name" ]; then
      print_row "$num" "$svc" "$method $tmpl" "$who" "$want" "$got_code" "FAIL"
      fail_row "код ответа верный, но в теле code=$got_name, ждали $expect_name (SPEC §4.2)"
    fi
  fi
  print_row "$num" "$svc" "$method $tmpl" "$who" "$want" "$got_code" "${res}${note:+ $note}"
  PASS=$((PASS + 1))
}

audit_row() {  # строка 28: после действий персонала число записей STAFF_ACCESS для B выросло
  local tries=0 ok=0 dl="-" dt="-" la tp res="OK" note="" facts=""
  DONE=$((DONE + 1))
  while [ "$tries" -lt 4 ]; do
    tries=$((tries + 1)); sleep 4      # реле outbox отправляет события раз в ~0,5 с
    ok=1; dl="-"; dt="-"
    if [ "$HAVE_LOG" = 1 ]; then la="$(count_log)"; dl=$(( ${la:-0} - LOG0 )); [ "$dl" -ge 1 ] || ok=0; fi
    if [ "$HAVE_TOPIC" = 1 ]; then tp="$(count_topic)"; dt=$(( ${tp:-0} - TOP0 )); [ "$dt" -ge 1 ] || ok=0; fi
    [ "$ok" = 1 ] && break
  done
  facts=""
  [ "$HAVE_LOG" = 1 ] && facts="log+$dl"
  [ "$HAVE_TOPIC" = 1 ] && facts="${facts:+$facts }topic+$dt"
  if [ "$ok" = 1 ]; then
    if [ "$HAVE_TOPIC" = 1 ] && [ "$dt" -lt 3 ]; then
      res="OK*"; note="(в топике +$dt, ожидалось 3: account 1 + payment-api 2)"; WARN=$((WARN + 1))
    fi
    print_row 28 staff "STAFF_ACCESS targetProfileId={PB}" OP ">=1" "$facts" "${res}${note:+ $note}"
    PASS=$((PASS + 1))
  else
    print_row 28 staff "STAFF_ACCESS targetProfileId={PB}" OP ">=1" "$facts" "FAIL"
    fail_row "записей не прибавилось после $tries попыток (лог: $dl, топик: $dt). Проверьте: LOG указывает на лог account? реле outbox
         account и payment-api работает? топик staff.access существует? Чтение персоналом аудируется в account и payment-api (SPEC §4.4)."
  fi
}

echo
echo "== Проверки (первое несовпадение останавливает прогон) =="
echo "   PA=$PA PB=$PB   who: - без токена, A/B клиенты (USER), OP оператор, AD администратор; want/got — HTTP-код"
print_row 'No' 'service' 'request' 'who' 'want' 'got' 'result'
printf ' %s\n' "------------------------------------------------------------------------------------------------------"
while IFS='|' read -r -u 3 num svc method tmpl who want bodykey; do
  [ -n "$num" ] || continue
  if [ "$svc" = staff ]; then audit_row; else run_row "$num" "$svc" "$method" "$tmpl" "$who" "$want" "$bodykey"; fi
done 3<<EOF
$ROWS
EOF

finish 0
