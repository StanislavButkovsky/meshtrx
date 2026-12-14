#!/usr/bin/env bash
# Установка и обновление службы карты покрытия на сервере сайта.
# Запускать с машины разработчика: server/coverage/install.sh
# Повторный запуск безопасен: обновляет код и конфиг, секреты не трогает.
#
# Секреты создаются на сервере и в репозиторий не попадают:
#   /etc/meshtrx-coverage/env                    — общий секрет nginx↔служба
#   /root/.config/meshtrx/coverage-admin.txt     — логин и пароль админки
set -euo pipefail
cd "$(dirname "$0")"
HOST=${MESHTRX_SITE_HOST:-meshtrx-site}

scp -q coverage_server.py meshtrx-coverage.service nginx-coverage.conf.in "$HOST:/tmp/"
# Почта для писем о новых заявках: тот же ящик, что у obd-app/scout.
# Копируется только при первом запуске; без файла служба просто не пишет.
MAIL=${COVERAGE_MAIL_SRC:-$HOME/.config/chekavto/scout/mail.json}
if [ -f "$MAIL" ] && ! ssh "$HOST" test -s /etc/meshtrx-coverage/mail.json; then
  python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); d.pop("via",None); print(json.dumps(d))' "$MAIL" \
    | ssh "$HOST" 'install -d -m 700 /etc/meshtrx-coverage && umask 077 && cat > /etc/meshtrx-coverage/mail.json.new'
fi
ssh "$HOST" bash -s <<'REMOTE'
set -euo pipefail
id meshtrx-coverage >/dev/null 2>&1 || useradd --system --no-create-home --shell /usr/sbin/nologin meshtrx-coverage
install -d -m 755 /opt/meshtrx-coverage
install -m 644 /tmp/coverage_server.py /opt/meshtrx-coverage/coverage_server.py
install -d -m 755 -o meshtrx-coverage -g meshtrx-coverage /var/lib/meshtrx-coverage /var/lib/meshtrx-coverage/public
install -d -m 700 /etc/meshtrx-coverage /root/.config/meshtrx

if [ ! -s /etc/meshtrx-coverage/env ]; then
  umask 077
  echo "COVERAGE_ADMIN_SECRET=$(openssl rand -hex 24)" > /etc/meshtrx-coverage/env
fi
if [ -s /etc/meshtrx-coverage/mail.json.new ]; then
  mv /etc/meshtrx-coverage/mail.json.new /etc/meshtrx-coverage/mail.json
fi
if [ -f /etc/meshtrx-coverage/mail.json ]; then
  chown root:meshtrx-coverage /etc/meshtrx-coverage /etc/meshtrx-coverage/mail.json
  chmod 750 /etc/meshtrx-coverage; chmod 640 /etc/meshtrx-coverage/mail.json
fi
SECRET=$(sed -n 's/^COVERAGE_ADMIN_SECRET=//p' /etc/meshtrx-coverage/env)

if [ ! -s /etc/nginx/meshtrx-coverage.htpasswd ]; then
  umask 077
  PASS=$(openssl rand -base64 18 | tr -d '/+=' | cut -c1-20)
  printf 'admin:%s\n' "$(openssl passwd -apr1 "$PASS")" > /etc/nginx/meshtrx-coverage.htpasswd
  chown root:www-data /etc/nginx/meshtrx-coverage.htpasswd; chmod 640 /etc/nginx/meshtrx-coverage.htpasswd
  printf 'https://meshtrx.ru/admin/coverage/\nлогин: admin\nпароль: %s\n' "$PASS" > /root/.config/meshtrx/coverage-admin.txt
  chmod 600 /root/.config/meshtrx/coverage-admin.txt
  echo "пароль админки записан в /root/.config/meshtrx/coverage-admin.txt"
fi

umask 077
sed "s|@ADMIN_SECRET@|$SECRET|" /tmp/nginx-coverage.conf.in > /etc/nginx/snippets/meshtrx-coverage.conf
chmod 600 /etc/nginx/snippets/meshtrx-coverage.conf
rm -f /tmp/coverage_server.py /tmp/nginx-coverage.conf.in

install -m 644 /tmp/meshtrx-coverage.service /etc/systemd/system/meshtrx-coverage.service
rm -f /tmp/meshtrx-coverage.service
systemctl daemon-reload
systemctl enable --now meshtrx-coverage >/dev/null 2>&1
systemctl restart meshtrx-coverage

SITE=/etc/nginx/sites-enabled/meshtrx
if ! grep -q 'snippets/meshtrx-coverage.conf' "$SITE"; then
  cp -a "$(readlink -f "$SITE")" "/root/nginx-meshtrx.bak-$(date +%Y%m%d-%H%M%S)"
  # Только в HTTPS-блок: строка сразу после «index index.html;» — она там одна
  sed -i '0,/^    index index.html;$/s//    index index.html;\n\n    include \/etc\/nginx\/snippets\/meshtrx-coverage.conf;/' "$(readlink -f "$SITE")"
fi
if nginx -t 2>/tmp/nginx-t.log; then
  systemctl reload nginx
else
  cat /tmp/nginx-t.log >&2
  echo "nginx -t не прошёл — конфиг не применён, верните копию из /root/nginx-meshtrx.bak-*" >&2
  exit 1
fi
sleep 1
systemctl is-active meshtrx-coverage
REMOTE
