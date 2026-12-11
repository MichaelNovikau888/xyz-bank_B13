#!/usr/bin/env bash
# Смоук B6 с валидными токенами на живом payment-api.
#
# Что делает: выпускает токены ADMIN / OPERATOR / USER через JwtIssuer (scripts/MintToken.java) и проверяет
# коды ответа payment-api. Запуск из любого места:  bash scripts/smoke-b6-valid-token.sh
#
# Условия:
#   * payment-api запущен на $BASE (по умолчанию http://localhost:8079) с ТЕМ ЖЕ JWT_SECRET_KEY,
#     что экспортирован в этом окне;
#   * модуль bank-security-core собран (mvn -q -DskipTests -pl common/bank-security-core install).
set -u

BASE="${BASE:-http://localhost:8079}"
SELF_PROFILE=1001      # профиль, который «принадлежит» токену USER
OTHER_PROFILE=1002     # чужой профиль
CORE=common/bank-security-core

if [ -z "${JWT_SECRET_KEY:-}" ]; then
  echo "JWT_SECRET_KEY не задан. Экспортируйте тот же секрет, с которым запущен payment-api." >&2
  exit 2
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT" || exit 2

# --- сервис жив? ---------------------------------------------------------------------------------------
health="$(curl -s -o /dev/null -w '%{http_code}' "$BASE/actuator/health")"
if [ "$health" != "200" ]; then
  echo "payment-api не отвечает на $BASE/actuator/health (код: $health). Запустите сервис и повторите." >&2
  exit 2
fi

# --- classpath для MintToken ---------------------------------------------------------------------------
if [ ! -d "$CORE/target/classes" ]; then
  echo "Нет $CORE/target/classes. Выполните: mvn -q -DskipTests -pl $CORE install" >&2
  exit 2
fi
CP_FILE="$CORE/target/smoke-cp.txt"
if [ ! -s "$CP_FILE" ]; then
  echo "Собираю classpath (один раз)..."
  if command -v cygpath >/dev/null 2>&1; then OUT="$(cygpath -m "$ROOT")/$CP_FILE"; else OUT="$ROOT/$CP_FILE"; fi
  mvn -q -pl "$CORE" dependency:build-classpath "-Dmdep.outputFile=$OUT" || {
    echo "Не удалось собрать classpath командой mvn dependency:build-classpath." >&2
    exit 2
  }
fi
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) SEP=';' ;; *) SEP=':' ;; esac
CP="$(tr -d '\r\n' < "$CP_FILE")${SEP}${CORE}/target/classes"

# --- токены --------------------------------------------------------------------------------------------
TOKENS="$(java -cp "$CP" scripts/MintToken.java "$SELF_PROFILE" 2>&1)"
rc=$?
TOKENS="$(printf '%s' "$TOKENS" | tr -d '\r')"
if [ $rc -ne 0 ]; then
  echo "MintToken завершился с ошибкой:" >&2
  echo "$TOKENS" >&2
  exit 2
fi
tok() { printf '%s\n' "$TOKENS" | awk -v r="$1" '$1==r {print $2}'; }
ADMIN="$(tok ADMIN)"; OPERATOR="$(tok OPERATOR)"; USER_T="$(tok USER)"
if [ -z "$ADMIN" ] || [ -z "$OPERATOR" ] || [ -z "$USER_T" ]; then
  echo "Не удалось получить все три токена. Вывод MintToken:" >&2
  echo "$TOKENS" >&2
  exit 2
fi

# --- проверки ------------------------------------------------------------------------------------------
PASS=0; FAIL=0
BODY='{"recipientAccount":"40702810000000000001","amount":10.50,"currency":"RUB","description":"smoke"}'

check() {  # описание  ожидаемый_код  метод  путь  токен  [тело]
  local desc="$1" want="$2" method="$3" path="$4" token="$5" body="${6:-}"
  local -a args=(-s -o /dev/null -w '%{http_code}' -X "$method" "$BASE$path")
  [ -n "$token" ] && args+=(-H "Authorization: Bearer $token")
  [ -n "$body" ] && args+=(-H 'Content-Type: application/json' -d "$body")
  local got
  got="$(curl "${args[@]}")"
  if [ "$got" = "$want" ]; then
    printf '  OK    %s -> %s\n' "$desc" "$got"; PASS=$((PASS + 1))
  else
    printf '  FAIL  %s -> ожидали %s, получили %s\n' "$desc" "$want" "$got"; FAIL=$((FAIL + 1))
  fi
}

echo "Смоук B6: $BASE (USER = профиль $SELF_PROFILE)"
check "без токена: GET /payments"                  401 GET  /api/v1/payments ""
check "ADMIN: GET /payments"                       200 GET  /api/v1/payments "$ADMIN"
check "OPERATOR: GET /payments"                    200 GET  /api/v1/payments "$OPERATOR"
check "USER: GET /payments (только персонал)"      403 GET  /api/v1/payments "$USER_T"
check "USER: свои платежи /clients/$SELF_PROFILE/payments"   200 GET /api/v1/clients/$SELF_PROFILE/payments "$USER_T"
check "USER: чужие платежи /clients/$OTHER_PROFILE/payments" 403 GET /api/v1/clients/$OTHER_PROFILE/payments "$USER_T"
check "OPERATOR: чужие платежи /clients/$OTHER_PROFILE/payments" 200 GET /api/v1/clients/$OTHER_PROFILE/payments "$OPERATOR"
check "ADMIN: чужие платежи /clients/$OTHER_PROFILE/payments"    200 GET /api/v1/clients/$OTHER_PROFILE/payments "$ADMIN"
check "ADMIN: POST /payments (создаёт только USER)" 403 POST /api/v1/payments "$ADMIN" "$BODY"
check "OPERATOR: POST /payments (создаёт только USER)" 403 POST /api/v1/payments "$OPERATOR" "$BODY"

echo
echo "Итого: OK=$PASS, FAIL=$FAIL"
echo "Дополнительно проверьте лог сервиса: чтение чужих платежей персоналом должно оставить строки STAFF_ACCESS."
[ "$FAIL" -eq 0 ]

