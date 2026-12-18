#!/data/data/com.termux/files/usr/bin/bash
# ============================================================
# Termux 端：一键启动车机后台长时间监控  v2.0
#
# 用法: bash Termux一键_启动监控.sh [分钟数，默认15] [采样间隔秒，默认5]
# 作用: 推送脚本 -> 用 setsid 脱离会话启动 -> 实地验证真的在跑
#       启动成功后你就可以锁屏去开车。
#
# v2 改进：
#   - 用 setsid 脱离 adb 会话（比 nohup 更扛杀，adb 断开也不会被清）
#   - 启动后真验证：不只看文件，还检查进程是否存活
#   - 清掉上一次可能残留的采集进程，避免两份脚本同时写
#   - 支持"提前结束"：车机上生成 STOP 文件即可
# ============================================================

MIN=${1:-15}
INTERVAL=${2:-5}
SEC=$((MIN * 60))
REMOTE=/data/local/tmp/decode_monitor.sh
OUTDIR=/sdcard/decode_mon

echo "===== 启动车机解码监控（${MIN} 分钟）====="

# 1. 确认 adb 连接，并记下设备地址（root 后无线连接需用它重连）
DEV_ADDR=$(adb devices | grep -E ':5555|:5556|:5557' | awk '{print $1}' | head -1)
if ! adb devices | grep -q 'device$'; then
  echo "[错误] 车机未连接。请先: adb connect 10.40.72.188:5555"
  exit 1
fi
echo "[OK] 车机已连接${DEV_ADDR:+ ($DEV_ADDR)}"

# 1.5 尝试获取 root（确保 logcat 能抓全日志，含内核层 cedar 报错）
if [ "${NO_ROOT:-0}" = "1" ]; then
  echo "[信息] 跳过 root（NO_ROOT=1），假定另一个进程已获取"
  if ! adb devices | grep -q 'device$'; then
    echo "[错误] 车机未连接"
    exit 1
  fi
else
  echo "[信息] 尝试获取 root 权限..."
  adb root >/dev/null 2>&1
  ROOT_RC=$?
  sleep 2
  if [ -n "$DEV_ADDR" ]; then
    adb connect "$DEV_ADDR" >/dev/null 2>&1
  fi
  for i in 1 2 3 4 5 6 7 8; do
    adb devices | grep -q 'device$' && break
    sleep 1
  done
  if adb devices | grep -q 'device$'; then
    if [ "$ROOT_RC" -eq 0 ]; then
      echo "[OK] root 已获取，日志抓取将更完整"
    else
      echo "[信息] 已连接（shell 权限或已 root），继续"
    fi
  else
    echo "[警告] root 后连接异常，请手动执行: adb connect ${DEV_ADDR:-10.40.72.188:5555}"
    echo "       连上后重新运行本脚本即可"
    exit 1
  fi
fi

# 2. 清掉上一次可能还在跑的采集进程
#    注意要杀两类：脚本本身，以及它留下的 logcat 孤儿。
#    孤儿 logcat 的 cmdline 是 "logcat -v threadtime -f /sdcard/decode_mon/full.log"，
#    不含 decode_monitor.sh，所以只杀脚本杀不掉它；它持着已删除文件的句柄继续写，
#    白占车机空间又看不见。
#    模式必须写 '[d]ecode_monitor.sh'：pkill -f 匹配完整命令行，写裸字符串会把
#    执行它的 sh -c 自己也杀掉，后面的清理就断了。字符类 [d] 只打断字面匹配。
adb shell "pkill -f '[d]ecode_monitor.sh' 2>/dev/null; pkill -f '[l]ogcat.*[d]ecode_mon' 2>/dev/null; sleep 2; true" >/dev/null 2>&1
sleep 1

# 3. 推送采集脚本
SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
if [ ! -f "$SCRIPT_DIR/车机端_长时间监控.sh" ]; then
  echo "[错误] 找不到同目录下的 车机端_长时间监控.sh"
  exit 1
fi
adb push "$SCRIPT_DIR/车机端_长时间监控.sh" "$REMOTE" >/dev/null 2>&1
if [ $? -ne 0 ]; then
  echo "[错误] 脚本推送失败，检查车机存储空间与权限"
  exit 1
fi
adb shell "chmod 755 $REMOTE" 2>/dev/null
echo "[OK] 脚本已推送"

# 4. 清理旧数据 + 用 setsid 脱离会话启动
adb shell "rm -rf $OUTDIR; mkdir -p $OUTDIR" 2>/dev/null
adb shell "setsid sh $REMOTE $SEC $OUTDIR $INTERVAL >/dev/null 2>&1 < /dev/null &" 2>/dev/null
sleep 3

# 5. 实地验证：状态文件 + 进程存活（双条件）
#    不能用 ps | grep decode_monitor：Android 的 ps 显示的是 /proc/pid/comm，
#    对 "sh /data/local/tmp/decode_monitor.sh" 只会显示 "sh"，永远匹配不到。
#    改为从 state.txt 读脚本自报的 PID，再用 kill -0 确认它还活着。
V_OK=0
RPID=""
for i in 1 2 3 4 5 6; do
  RPID=$(adb shell "sed -n 's/^PID=//p' $OUTDIR/state.txt 2>/dev/null" 2>/dev/null | tr -d '\r')
  RSTAT=$(adb shell "sed -n 's/^STATUS=//p' $OUTDIR/state.txt 2>/dev/null" 2>/dev/null | tr -d '\r')
  if [ -n "$RPID" ] && [ "$RSTAT" = "RUNNING" ]; then
    if adb shell "kill -0 $RPID 2>/dev/null && echo alive" 2>/dev/null | grep -q alive; then
      V_OK=1
      break
    fi
  fi
  sleep 1
done

if [ "$V_OK" -eq 1 ]; then
  echo "[OK] 后台采集已启动并验证在跑（PID $RPID 存活、状态文件已生成）"
  echo ""
  echo "--- 车机端当前状态 ---"
  adb shell "cat $OUTDIR/state.txt 2>/dev/null" | tr -d '\r'
  echo "----------------------"
else
  echo "[错误] 启动验证失败。以下是车机端诊断信息："
  echo "[状态文件内容]"
  adb shell "cat $OUTDIR/state.txt 2>&1"
  echo "[PID 存活检查]"
  if [ -n "$RPID" ]; then
    adb shell "kill -0 $RPID 2>/dev/null && echo 'PID $RPID 存活' || echo 'PID $RPID 不存在'" 2>&1
  else
    echo "state.txt 里没读到 PID —— 脚本可能根本没起来"
  fi
  echo "[目录内容]"
  adb shell "ls -la $OUTDIR/ 2>&1"
  echo "[logcat 进程]"
  adb shell "ps -A 2>/dev/null | grep -i logcat | grep -v grep"
  echo "[脚本是否存在]"
  adb shell "ls -l $REMOTE 2>&1"
  echo "[当前身份]"
  adb shell "id 2>&1"
  echo ""
  echo "请把以上信息发给 AI 进一步定位。"
  exit 1
fi

echo ""
echo "=========================================="
echo "采样间隔: ${INTERVAL} 秒（只影响CPU曲线，不影响错误检测）"
echo "错误检测: 走全程日志，花屏一两秒的报错也不会漏"
echo ""
echo "现在请开始投屏，然后就可以锁屏去开车了。"
echo "车机会自己采集 ${MIN} 分钟，无需你盯着。"
echo ""
echo "想提前结束采集（不必等满 ${MIN} 分钟）："
echo "  bash Termux一键_提前结束.sh"
echo ""
echo "回来后取报告："
echo "  bash Termux一键_取报告.sh"
echo "=========================================="
