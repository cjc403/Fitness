#!/usr/bin/env bash
# V30 全量发布：把线上从 V23（2026-10-17 发布）升到与本地一致的 V30。
#
# 相对 v22 脚本的保留项（都是踩过坑后加的，不要删）：
#   - 备份失败立刻中止，不再"记条日志继续跑"
#   - 备份后校验确实是**新鲜**的 dump（默认 10 分钟内）
#   - 回滚同时恢复前端软链，不只回滚后端
#   - 发布前校验制品 sha256（有 SHA256SUMS 才校验）
#   - 登录页要断言 200，不是只打印状态码
#
# 本次新增：
#   - 切软链后 nginx -t && reload，避免"软链换了但仍在服务旧目录"
#   - 迁移后核对 member / sales_order / booking 行数不低于迁移前（防迁移误删）
#   - 数据库版本断言 V30
#
# 数据库迁移由应用启动时 Flyway 自动执行；**数据库不会自动回滚**。
# 发布前已在演练库 fitchain_rehearsal_v30 上跑过同一批迁移并核对基线。
set -Eeuo pipefail

RELEASE=20261119-full-v30
TARGET_VERSION=30
UPLOAD=/root/fitchain-release-20261119-v30
BACKUP=/var/lib/fitchain/releases/$RELEASE
FRONT=/var/www/fitchain-releases/$RELEASE
CURRENT=/var/www/fitchain-current
LIVE_JAR=/opt/fitchain/fitness-backend.jar
SERVICE=fitchain
BACKUP_FRESH_MINUTES=10

log() { echo "[$(date +%H:%M:%S)] $*"; }

rollback() {
  log "!! 校验未通过，回滚应用与前端（数据库保持已迁移状态，不自动回滚）"
  if [ -f "$BACKUP/fitness-backend.jar" ]; then
    install -m 0640 -o fitchain -g fitchain "$BACKUP/fitness-backend.jar" "$LIVE_JAR" || true
  fi
  if [ -n "${OLD_FRONT:-}" ] && [ -d "${OLD_FRONT:-}" ]; then
    ln -sfn "$OLD_FRONT" /var/www/fitchain-next-link
    mv -Tf /var/www/fitchain-next-link "$CURRENT"
    log "   前端已回滚到 $OLD_FRONT"
  fi
  systemctl start "$SERVICE" || true
  systemctl start fitchain-watchdog.timer 2>/dev/null || true
  log "   已回滚并启动"
}

abort_early() {
  log "!! $1 —— 中止发布，并把应用恢复起来"
  systemctl start "$SERVICE" || true
  systemctl start fitchain-watchdog.timer 2>/dev/null || true
  exit 1
}

log "⓪ 校验上传制品 sha256"
if [ -f "$UPLOAD/SHA256SUMS" ]; then
  ( cd "$UPLOAD" && sha256sum -c SHA256SUMS ) || abort_early "制品校验和不匹配"
else
  abort_early "缺少 SHA256SUMS，拒绝发布"
fi

log "① 停看门狗"
systemctl stop fitchain-watchdog.timer 2>/dev/null || true
systemctl stop fitchain-watchdog.service 2>/dev/null || true

log "② 停应用 → 存旧 jar + 记旧前端 → 备份数据库"
OLD_FRONT="$(readlink -f "$CURRENT" 2>/dev/null || true)"
[ -n "$OLD_FRONT" ] && log "   当前前端目录: $OLD_FRONT"
systemctl stop "$SERVICE"
install -d -m 0700 "$BACKUP"
cp -p "$LIVE_JAR" "$BACKUP/fitness-backend.jar"

# 迁移前的业务表基线（迁移后要核对不能变少）
PRE_MEMBER=$(sudo -u postgres psql -tAc "select count(*) from member" -d fitness_db)
PRE_ORDER=$(sudo -u postgres psql -tAc "select count(*) from sales_order" -d fitness_db)
PRE_BOOKING=$(sudo -u postgres psql -tAc "select count(*) from booking" -d fitness_db)
log "   迁移前基线: member=$PRE_MEMBER order=$PRE_ORDER booking=$PRE_BOOKING"

systemctl start fitchain-backup.service || abort_early "数据库备份服务返回非零，请查 journalctl -u fitchain-backup"

NEWEST_DUMP="$(ls -1t /var/lib/fitchain/backups/*.dump 2>/dev/null | head -1 || true)"
[ -n "$NEWEST_DUMP" ] || abort_early "没有找到任何数据库备份文件"
if [ -n "$(find "$NEWEST_DUMP" -mmin +$BACKUP_FRESH_MINUTES 2>/dev/null)" ]; then
  abort_early "最新备份 $NEWEST_DUMP 超过 $BACKUP_FRESH_MINUTES 分钟，疑似未真正生成"
fi
log "   备份就绪: $NEWEST_DUMP"

trap 'rollback' ERR

log "③ 铺前端并原子切换 current 软链"
install -d -m 0755 "$FRONT"
tar -xzf "$UPLOAD/frontend-dist.tar.gz" -C "$FRONT"
if [ -d "$FRONT/dist" ] && [ ! -f "$FRONT/index.html" ]; then
  mv "$FRONT/dist"/* "$FRONT"/ && rmdir "$FRONT/dist"
  log "   (已拍平压缩包内的 dist 目录)"
fi
[ -f "$FRONT/index.html" ] || { log "前端目录缺少 index.html"; false; }
ln -sfn "$FRONT" /var/www/fitchain-next-link
mv -Tf /var/www/fitchain-next-link "$CURRENT"
nginx -t && nginx -s reload

log "④ 换 jar 并启动（Flyway 将执行 V24→V$TARGET_VERSION）"
install -m 0640 -o fitchain -g fitchain "$UPLOAD/fitness-backend.jar" "$LIVE_JAR"
systemctl start "$SERVICE"

log "⑤ 校验"
for i in $(seq 1 60); do
  if curl -sf -m 2 http://127.0.0.1:9091/actuator/health >/dev/null 2>&1; then break; fi
  sleep 3
done
HEALTH=$(curl -s -m 5 http://127.0.0.1:9091/actuator/health || true)
echo "   健康检查: $HEALTH"
echo "$HEALTH" | grep -q '"status":"UP"' || { log "健康检查未通过"; false; }

VER=$(sudo -u postgres psql -tAc "select version from flyway_schema_history where success order by installed_rank desc limit 1" -d fitness_db)
echo "   数据库迁移版本: V$VER"
[ "$VER" = "$TARGET_VERSION" ] || { log "数据库版本不是 V$TARGET_VERSION，实际 V$VER"; false; }

POST_MEMBER=$(sudo -u postgres psql -tAc "select count(*) from member" -d fitness_db)
POST_ORDER=$(sudo -u postgres psql -tAc "select count(*) from sales_order" -d fitness_db)
POST_BOOKING=$(sudo -u postgres psql -tAc "select count(*) from booking" -d fitness_db)
echo "   迁移后基线: member=$POST_MEMBER order=$POST_ORDER booking=$POST_BOOKING"
[ "$POST_MEMBER" -ge "$PRE_MEMBER" ] || { log "会员数减少（$PRE_MEMBER → $POST_MEMBER），疑似迁移误删"; false; }
[ "$POST_ORDER" -ge "$PRE_ORDER" ] || { log "订单数减少（$PRE_ORDER → $POST_ORDER），疑似迁移误删"; false; }
[ "$POST_BOOKING" -ge "$PRE_BOOKING" ] || { log "预约数减少（$PRE_BOOKING → $POST_BOOKING），疑似迁移误删"; false; }

LOGIN=$(curl -s -o /dev/null -w '%{http_code}' -m 8 http://127.0.0.1/login || true)
echo "   本机访问登录页 HTTP: $LOGIN"
[ "$LOGIN" = "200" ] || { log "登录页返回 $LOGIN"; false; }

log "⑥ 恢复看门狗"
systemctl start fitchain-watchdog.timer 2>/dev/null || true
trap - ERR

log "发布会话完成：$RELEASE（目标版本 V$TARGET_VERSION）"
log "  旧版本备份: $BACKUP/fitness-backend.jar"
log "  旧前端目录: ${OLD_FRONT:-（未记录）}"
log "  前端目录:   $FRONT（current 已指向它）"
log "  回滚命令:   install -m 0640 -o fitchain -g fitchain $BACKUP/fitness-backend.jar $LIVE_JAR && systemctl start $SERVICE"
