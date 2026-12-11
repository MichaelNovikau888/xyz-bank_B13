#!/usr/bin/env bash
# Безопасный прогон тестов authorization:
#  1) проверяет, что правки на месте;
#  2) пишет вывод Maven в файл (терминал не заливает);
#  3) страхуется от «бесконечного лога»: если файл вырос больше лимита, останавливает прогон;
#  4) в конце печатает только итог и список упавших тестов.
cd "$(dirname "$0")/.." || exit 1
bash scripts/check-fixes.sh || { echo "Остановлено: сначала примените патч."; exit 1; }

LOG=auth-test.log
LIMIT=$((200*1024*1024))   # 200 МБ
: > "$LOG"
mvn -pl spring-boot-services/authorization -am test -Dsurefire.timeout=900 > "$LOG" 2>&1 &
PID=$!
while kill -0 "$PID" 2>/dev/null; do
  sleep 3
  SIZE=$(stat -c %s "$LOG" 2>/dev/null || echo 0)
  if [ "$SIZE" -gt "$LIMIT" ]; then
    echo "!!! Лог вырос больше 200 МБ за считанные секунды — это бесконечный цикл. Останавливаю прогон."
    kill "$PID" 2>/dev/null
    break
  fi
done
wait "$PID" 2>/dev/null

echo; echo "===== ИТОГ ====="
grep -E "Tests run: [0-9]+, Failures: [0-9]+, Errors: [0-9]+, Skipped: [0-9]+$|BUILD (SUCCESS|FAILURE)" "$LOG" | tail -n 4
echo; echo "===== УПАВШИЕ КЛАССЫ / ТЕСТЫ (первые 60) ====="
grep -E "^\[ERROR\] (Tests run:.*FAILURE|  )" "$LOG" | head -n 60
echo; echo "Полный лог: $(pwd)/$LOG  ($(du -h "$LOG" | cut -f1))"

