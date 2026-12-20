#!/data/data/com.termux/files/usr/bin/bash
# ============================================================
# 车机解码监控 · 主菜单（唯一入口）  v3.4
#
# v3.4 修改（2026-12-19）：
#   1. 新增菜单 9「扫描网络并连接」：自动识别手机/车机热点网段，
#      扫描存活 IP 和 5555 端口；只扫到 1 台时直接回车连接。
#   2. 未连接时自动尝试扫描连接（交互终端下）。
#   3. 明确所有结果保存在本脚本所在目录的「解码监控结果」下。
#
# v3.3 修改（2026-12-18）：
#   1. 新增菜单 8「打点」：卡顿/花屏时在另一个 Termux 窗口执行，
#      把车机时间写入车机端 markers.txt，取报告时自动按前后 15 秒切片。
#   2. 去掉「取不到完整帧」进度项（它是 D 级空转日志，不是丢帧）；
#      进度条只保留 错（硬错误）和 花（帧头缺失）。
#   3. 状态体检同步去掉该项，改为显示 帧头缺失 与 cedarc E 级。
#
# 用法:
#   bash 车机解码_主菜单.sh            # 交互菜单
#   bash 车机解码_主菜单.sh 1          # 一键全自动（默认10分钟）
#   bash 车机解码_主菜单.sh 1 30       # 一键全自动 30 分钟
#   bash 车机解码_主菜单.sh 3          # 状态体检
#   bash 车机解码_主菜单.sh 8          # 持续打点（卡顿按回车，q 退出）
#   bash 车机解码_主菜单.sh 9          # 扫描当前网络并连接车机
#
# 菜单项:
#   1 一键全自动（启动 → 盯进度 → 自动取报告 → 清理）
#   2 只启动采集（后台跑，稍后自己取）
#   3 状态体检（判断有没有中途断掉）
#   4 取报告
#   5 提前结束并取报告
#   6 连接检查（adb / 无线调试 / root）
#   7 全量日志抓取（原始日志落手机，可打点，给程序员）
#   8 持续打点（卡顿/花屏时按回车，q 退出）
#   9 扫描网络并连接（手机热点/车机热点/WiFi 都可以）
# ============================================================

OUTDIR=/sdcard/decode_mon
REMOTE=/data/local/tmp/decode_monitor.sh
DIR=$(cd "$(dirname "$0")" && pwd)
POLL=${POLL:-15}

# ---------- 颜色（非终端输出时自动关闭） ----------
if [ -t 1 ]; then
  C_OK=$'\033[32m'; C_WARN=$'\033[33m'; C_ERR=$'\033[31m'
  C_CYAN=$'\033[36m'; C_DIM=$'\033[2m'; C_RST=$'\033[0m'
else
  C_OK=""; C_WARN=""; C_ERR=""; C_CYAN=""; C_DIM=""; C_RST=""
fi

ok()   { printf "  ${C_OK}[OK]${C_RST} %s\n" "$*"; }
warn() { printf "  ${C_WARN}[!]${C_RST} %s\n" "$*"; }
err()  { printf "  ${C_ERR}[×]${C_RST} %s\n" "$*"; }
info() { printf "  ${C_DIM}%s${C_RST}\n" "$*"; }

line() { printf "  ${C_DIM}────────────────────────────────────────${C_RST}\n"; }

fmt() { printf '%02d:%02d' $(($1 / 60)) $(($1 % 60)); }

# ---------- adb 基础 ----------
dev_addr() { adb devices 2>/dev/null | awk '/:555[5-7].*device$/{print $1; exit}'; }

ensure_conn() {
  ADDR=$(dev_addr)
  if [ -n "$ADDR" ]; then return 0; fi
  if [ -t 0 ] && [ -f "$DIR/局域网扫描连接.sh" ]; then
    bash "$DIR/局域网扫描连接.sh" || true
    ADDR=$(dev_addr)
    [ -n "$ADDR" ] && return 0
  fi
  return 1
}

state_raw() { adb shell "cat $OUTDIR/state.txt 2>/dev/null" 2>/dev/null | tr -d '\r'; }
getv()      { printf '%s\n' "$1" | sed -n "s/^$2=//p" | head -1; }

# 采集进程是否存活
proc_pid() { getv "$(state_raw)" PID; }
proc_alive() {
  pp=$(proc_pid)
  [ -n "$pp" ] || return 1
  case "$pp" in ''|*[!0-9]*) return 1 ;; esac
  adb shell "kill -0 $pp 2>/dev/null && echo alive" 2>/dev/null | grep -q alive
}
log_bytes() {
  v=$(adb shell "stat -c %s $OUTDIR/full.log 2>/dev/null" 2>/dev/null | tr -d '\r ')
  case "$v" in ''|*[!0-9]*) v=0 ;; esac
  printf '%s' "$v"
}
human_mb() { awk -v b="$1" 'BEGIN{ if(b<0)b=0; if(b<1048576) printf "%.0f KB", b/1024; else printf "%.1f MB", b/1048576 }'; }
script_exists() {
  [ "$(adb shell "test -f $REMOTE && echo yes" 2>/dev/null | tr -d '\r')" = "yes" ]
}

# ============================================================
# 8. 打点
# ============================================================
mark_one() {
  local T="$1" TS
  TS=$(adb shell "date '+%m-%d %H:%M:%S'" 2>/dev/null | tr -d '\r')
  case "$TS" in
    [0-9][0-9]-[0-9][0-9]\ [0-9][0-9]:[0-9][0-9]:[0-9][0-9]) ;;
    *)
      # 连接可能中途掉了，重连后再试一次
      if ensure_conn "$(dev_addr)"; then
        TS=$(adb shell "date '+%m-%d %H:%M:%S'" 2>/dev/null | tr -d '\r')
      fi
      case "$TS" in
        [0-9][0-9]-[0-9][0-9]\ [0-9][0-9]:[0-9][0-9]:[0-9][0-9]) ;;
        *) err "获取车机时间失败（返回: ${TS:-空}）"; return 1 ;;
      esac
      ;;
  esac
  if adb shell "mkdir -p $OUTDIR; echo '$TS' >> $OUTDIR/markers.txt" >/dev/null 2>&1; then
    ok "已打点 #${T}: ${TS}（车机时间）"
    return 0
  else
    err "写打点文件失败"
    return 1
  fi
}

mark_now() {
  printf "\n"
  printf "  ${C_CYAN}═══ 卡顿打点 ═══${C_RST}\n"
  if ! ensure_conn "$(dev_addr)"; then
    err "车机未连接"
    return 1
  fi
  ST=$(state_raw)
  if ! printf '%s\n' "$ST" | grep -q '^STATUS=RUNNING'; then
    warn "未检测到运行中的采集；打点仍会写入，但下次启动监控会清空 markers.txt"
    info "建议先启动菜单 1/2，再进入本模式"
  fi

  # 非交互（管道/脚本）只打一次，保持旧用法；交互终端进入持续打点。
  if [ ! -t 0 ]; then
    mark_one 1 || return 1
    info "取报告时会按这个时间前后 15 秒切出日志并统计关键事件"
    return 0
  fi

  printf "  ${C_DIM}持续打点模式：卡顿时按回车；输入 q 回车退出${C_RST}\n"
  N=0
  while :; do
    printf "  ${C_CYAN}[打点 ${N}]${C_RST} 按回车打点，q 退出: "
    read -r KEY || break
    case "$KEY" in
      q|Q|quit|exit|0) break ;;
    esac
    N=$((N + 1))
    mark_one "$N" || warn "本次打点失败，可再按回车重试"
  done
  if [ "$N" -gt 0 ]; then
    ok "共打点 ${N} 次；取报告时会按每个时间点前后 15 秒切片"
  else
    info "未打点"
  fi
  return 0
}

# ============================================================
# 3. 状态体检
# ============================================================
health_check() {
  printf "\n"
  printf "  ${C_CYAN}═══ 采集状态体检 ═══${C_RST}\n"

  if ! ensure_conn "$(dev_addr)"; then
    err "车机未连接"
    info "先执行: adb connect 车机IP:5555（可在菜单 6 做连接检查）"
    return 1
  fi
  ok "连接正常${ADDR:+ ($ADDR)}"

  ST=$(state_raw)
  if [ -z "$ST" ]; then
    warn "未找到状态文件 $OUTDIR/state.txt"
    if script_exists; then
      info "脚本还在，但没有状态文件 —— 可能刚启动还没写，或 sdcard 不可写"
    else
      info "脚本也不在 —— 说明从未启动过，或上次已取报告并清理"
    fi
    info "若刚启动过，等 5 秒再试一次"
    return 1
  fi

  STATUS=$(getv "$ST" STATUS)
  ELAPSED=$(getv "$ST" ELAPSED)
  DUR=$(getv "$ST" DURATION)
  NOWIN=$(getv "$ST" NOW)
  [ -z "$ELAPSED" ] && ELAPSED=0
  [ -z "$DUR" ] && DUR=0

  TMO=$(getv "$ST" TIMEOUT); RST=$(getv "$ST" RESET)
  NBF=$(getv "$ST" NOBUF);   DRP=$(getv "$ST" DROP)
  BS=$(getv "$ST" BADSLICE); CE=$(getv "$ST" CEDE)
  for v in TMO RST NBF DRP BS CE; do
    eval "vv=\$$v"; case "$vv" in ''|*[!0-9]*) eval "$v=0" ;; esac
  done
  HARD=$((TMO + RST + NBF + DRP))

  RP=$(proc_pid)
  if proc_alive; then P1=1; else P1=""; fi
  L1=$(log_bytes); [ -z "$L1" ] && L1=0
  HB1=$(adb shell "cat $OUTDIR/heartbeat 2>/dev/null" 2>/dev/null | tr -d '\r')
  S1=$ELAPSED

  printf "  状态      : %s（已跑 %s / 计划 %s）\n" "${STATUS:-未知}" "$(fmt $ELAPSED)" "$(fmt $DUR)"
  [ -n "$P1" ] && printf "  采集进程  : ${C_OK}在${C_RST}  PID %s\n" "$RP" \
               || printf "  采集进程  : ${C_ERR}不在${C_RST}（state.txt 记录 PID %s）\n" "${RP:-无}"
  printf "  日志大小  : %s\n" "$(human_mb "$L1")"
  if [ "$HB1" = "DONE" ]; then
    printf "  心跳      : ${C_OK}DONE（已收尾）${C_RST}\n"
  elif [ -n "$HB1" ] && [ -n "$NOWIN" ]; then
    AGE=$((NOWIN - HB1)); [ "$AGE" -lt 0 ] && AGE=0
    if [ "$AGE" -le $((POLL * 2)) ]; then
      printf "  心跳      : ${C_OK}%s 秒前（新鲜）${C_RST}\n" "$AGE"
    else
      printf "  心跳      : ${C_WARN}%s 秒前（偏旧）${C_RST}\n" "$AGE"
    fi
  else
    printf "  心跳      : ${C_WARN}缺失${C_RST}\n"
  fi

  printf "  ${C_DIM}采样中，等 4 秒看是否仍在推进...${C_RST}\r"
  sleep 4
  printf "                                                            \r"
  ST2=$(state_raw)
  E2=$(getv "$ST2" ELAPSED); [ -z "$E2" ] && E2=0
  if proc_alive; then P2=1; else P2=""; fi
  L2=$(log_bytes); [ -z "$L2" ] && L2=0

  DE=$((E2 - S1)); DL=$((L2 - L1))
  printf "  4 秒内    : 进度 +%ss，日志 +%s\n" "$DE" "$(human_mb "$DL")"
  printf "  累计错误  : %s 次（解不过来）\n" "$HARD"
  printf "  帧头缺失  : %s 次（花屏直接证据）\n" "$BS"
  printf "  cedarc E级: %s 次（兜底）\n" "$CE"
  if script_exists; then
    printf "  脚本文件  : 在\n"
  else
    printf "  脚本文件  : 已自毁（正常结束才会自删）\n"
  fi
  printf "\n"

  if [ "$STATUS" = "FINISHED" ]; then
    printf "  【判定】${C_OK}已正常结束${C_RST}\n"
    info "去菜单 4 取报告即可"
    return 0
  fi

  if [ -z "$P2" ]; then
    printf "  【判定】${C_ERR}采集已中断（进程不在了）${C_RST}\n"
    info "常见原因：车机把 adb 拉起的进程组清掉 / 系统内存回收 / 手动 kill"
    info "已有数据仍可取：菜单 4 会拉回当前进度并本地分析"
    return 2
  fi

  if [ "$DE" -le 0 ]; then
    printf "  【判定】${C_WARN}进程在，但进度停滞（疑似卡住）${C_RST}\n"
    info "可能正在等 IO 或被系统限流；再观察 1 分钟，仍不动就重跑"
    return 3
  fi

  if [ "$DL" -le 0 ]; then
    printf "  【判定】${C_WARN}进度在走，但日志没增长${C_RST}\n"
    info "logcat 可能没抓到（守护会重启它），数据可能不完整"
    return 4
  fi

  printf "  【判定】${C_OK}正常运行中${C_RST}\n"
  PCT=$((E2 * 100 / (DUR > 0 ? DUR : 1)))
  [ "$PCT" -gt 100 ] && PCT=100
  info "已完成 ${PCT}%，预计还要 $(( (DUR - E2) / 60 )) 分钟"
  return 0
}

# ============================================================
# 1. 一键全自动
# ============================================================
auto_flow() {
  MIN=$1
  if [ -z "$MIN" ]; then
    printf "\n  采集几分钟？（直接回车 = 10）: "
    read -r MIN || MIN=10
    [ -z "$MIN" ] && MIN=10
  fi
  case "$MIN" in ''|*[!0-9]*) MIN=10 ;; esac
  SEC=$((MIN * 60))

  WAKE=0
  command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock >/dev/null 2>&1 && WAKE=1

  printf "\n  ${C_CYAN}═══ 一键全自动 · %s 分钟 ═══${C_RST}\n" "$MIN"

  bash "$DIR/Termux一键_启动监控.sh" "$MIN" 5
  if [ $? -ne 0 ]; then
    err "启动失败，已中止"
    [ "$WAKE" -eq 1 ] && termux-wake-unlock >/dev/null 2>&1
    return 1
  fi
  ADDR=$(dev_addr)

  printf "\n  ${C_DIM}采集进行中 —— 现在去投屏，然后保持屏幕亮着${C_RST}\n"
  printf "  ${C_DIM}卡顿时在另一个 Termux 窗口执行: bash %s 8 打点${C_RST}\n" "$0"
  printf "  ${C_DIM}按一次 Ctrl+C 可提前收尾并出报告${C_RST}\n\n"

  ABORT=0
  ABORTED_NOT_FINISHED=0
  trap 'ABORT=1' INT
  ITER=0; LAST=-1; SAME=0; CARD=0; RESULT=""
  DEADLINE=$(( $(date +%s) + SEC + 120 ))

  while :; do
    ITER=$((ITER + 1))
    if ! adb devices 2>/dev/null | grep -q 'device$'; then
      [ -n "${ADDR:-}" ] && adb connect "$ADDR" >/dev/null 2>&1
    fi

    ST=$(state_raw)
    STATUS=$(getv "$ST" STATUS)
    EL=$(getv "$ST" ELAPSED); [ -z "$EL" ] && EL=0
    case "$EL" in ''|*[!0-9]*) EL=0 ;; esac

    T=$(getv "$ST" TIMEOUT); R=$(getv "$ST" RESET)
    N=$(getv "$ST" NOBUF);   D=$(getv "$ST" DROP)
    BS=$(getv "$ST" BADSLICE)
    for v in T R N D BS; do
      eval "vv=\$$v"; case "$vv" in ''|*[!0-9]*) eval "$v=0" ;; esac
    done
    HARD=$((T + R + N + D))

    E=$EL; [ "$E" -gt "$SEC" ] && E=$SEC
    PCT=$((E * 100 / SEC))
    BW=22; FILL=$((PCT * BW / 100)); EMPTY=$((BW - FILL))
    BAR="$(printf '%*s' "$FILL" '' | tr ' ' '#')$(printf '%*s' "$EMPTY" '' | tr ' ' '-')"
    LEFT=$((SEC - E))

    if [ "$HARD" -gt 0 ]; then HC=$C_ERR; else HC=$C_OK; fi
    if [ "$BS" -gt 0 ]; then BC=$C_ERR; else BC=$C_OK; fi
    printf "\r  [%s] %3d%%  %s/%s  剩 %s  ${HC}错:%-2s${C_RST} ${BC}花:%-2s${C_RST}  " \
      "$BAR" "$PCT" "$(fmt $E)" "$(fmt $SEC)" "$(fmt $LEFT)" "$HARD" "$BS"

    [ $((ITER % 4)) -eq 0 ] && printf "\n"

    if [ "$ABORT" -eq 1 ]; then
      adb shell "touch $OUTDIR/STOP" >/dev/null 2>&1
      WAIT_DONE=0
      WI=1
      while [ "$WI" -le 90 ]; do
        STW=$(state_raw)
        if printf '%s' "$STW" | grep -q '^STATUS=FINISHED'; then
          WAIT_DONE=1
          break
        fi
        sleep 1
        WI=$((WI + 1))
      done
      if [ "$WAIT_DONE" -eq 1 ]; then
        RESULT="手动中断（车机已收尾）"
      else
        ABORTED_NOT_FINISHED=1
        RESULT="手动中断（车机仍在收尾，未取报告）"
      fi
      break
    fi
    if [ "$STATUS" = "FINISHED" ]; then
      RESULT="采集完成"
      break
    fi
    if [ -n "$STATUS" ] && [ "$EL" = "$LAST" ]; then
      SAME=$((SAME + 1))
      if [ "$SAME" -ge 3 ]; then
        if proc_alive; then
          CARD=$((CARD + 1))
          if [ "$CARD" -ge 6 ]; then
            RESULT="采集进度长时间不动（进程仍在），取回当前数据"
            break
          fi
        else
          RESULT="采集进程已退出，取回已有数据"
          break
        fi
      fi
    else
      SAME=0
      CARD=0
    fi
    LAST=$EL

    if [ "$(date +%s)" -gt "$DEADLINE" ]; then
      RESULT="等待超时，取回当前已有数据"
      break
    fi
    sleep "$POLL"
  done

  trap - INT
  if [ "$ABORTED_NOT_FINISHED" -eq 1 ]; then
    printf "\n\n  ${C_WARN}── %s ──${C_RST}\n" "$RESULT"
    warn "为避免误删，未强制取报告；请稍后用菜单 4 取报告"
    [ "$WAKE" -eq 1 ] && termux-wake-unlock >/dev/null 2>&1
    return 1
  fi
  printf "\n\n  ${C_CYAN}── %s，开始取报告 ──${C_RST}\n\n" "$RESULT"
  sleep 2
  bash "$DIR/Termux一键_取报告.sh"
  RC=$?

  [ "$WAKE" -eq 1 ] && termux-wake-unlock >/dev/null 2>&1
  printf "\n"
  line
  if [ "$RC" -eq 0 ]; then
    ok "全流程结束，结果在 $DIR/解码监控结果/"
  else
    warn "取报告阶段有异常，数据可能仍在车机 $OUTDIR/"
  fi
  line
  return $RC
}

# ============================================================
# 2. 只启动
# ============================================================
start_only() {
  MIN=$1
  if [ -z "$MIN" ]; then
    printf "\n  采集几分钟？（直接回车 = 15）: "
    read -r MIN || MIN=15
    [ -z "$MIN" ] && MIN=15
  fi
  case "$MIN" in ''|*[!0-9]*) MIN=15 ;; esac
  bash "$DIR/Termux一键_启动监控.sh" "$MIN" 5
  RC=$?
  if [ "$RC" -eq 0 ]; then
    printf "\n"
    info "采集在车机后台跑，锁屏不影响"
    info "随时用菜单 3 看状态，菜单 4 取报告，菜单 8 打点"
  fi
  return $RC
}

# ============================================================
# 4/5/6/7
# ============================================================
fetch_report() { bash "$DIR/Termux一键_取报告.sh"; }

stop_early() { bash "$DIR/Termux一键_提前结束.sh"; }

full_log() {
  printf "\n"
  info "原始日志直接存手机，不占车机存储；花屏时按回车自动记时间点"

  ST0=$(adb shell "cat $OUTDIR/state.txt 2>/dev/null" 2>/dev/null | tr -d '\r')
  NR=0
  if printf '%s' "$ST0" | grep -q '^STATUS=RUNNING'; then
    warn "检测到车机端采集正在运行，本次自动跳过 root 以免打断它"
    NR=1
  fi

  printf "\n  抓几分钟？（0 = 手动按 q 结束，直接回车 = 0）: "
  read -r M || M=0
  case "$M" in ''|*[!0-9]*) M=0 ;; esac
  if [ "$NR" -eq 1 ]; then
    NO_ROOT=1 bash "$DIR/Termux全量日志抓取.sh" "$M"
  else
    bash "$DIR/Termux全量日志抓取.sh" "$M"
  fi
}

scan_connect() {
  if [ ! -f "$DIR/局域网扫描连接.sh" ]; then
    err "缺少 局域网扫描连接.sh"
    return 1
  fi
  bash "$DIR/局域网扫描连接.sh"
  RC=$?
  ADDR=$(dev_addr)
  if [ "$RC" -eq 0 ] && [ -n "$ADDR" ]; then
    ok "已连接: $ADDR"
    return 0
  fi
  return 1
}

conn_check() {
  printf "\n"
  printf "  ${C_CYAN}═══ 连接检查 ═══${C_RST}\n"
  command -v adb >/dev/null 2>&1 || { err "未安装 adb"; return 1; }
  ok "adb: $(adb version 2>/dev/null | head -1)"

  A=$(dev_addr)
  if [ -n "$A" ]; then
    ok "已连接: $A"
  elif [ -t 0 ] && [ -f "$DIR/局域网扫描连接.sh" ]; then
    warn "未连接，开始扫描当前网络..."
    bash "$DIR/局域网扫描连接.sh" || true
    A=$(dev_addr)
  fi

  if [ -z "$A" ]; then
    err "仍未连上。逐条排查："
    info "1) 手机与车机是否同一 WiFi / 车机热点"
    info "2) 车机无线调试是否打开（端口一般 5555）"
    info "3) 车机屏幕是否弹过调试授权，需点“允许”"
    info "4) 试: adb connect 车机IP:5555"
    return 1
  fi

  printf "  设备信息  : %s\n" "$(adb shell "getprop ro.product.model 2>/dev/null" | tr -d '\r')"
  printf "  安卓版本  : %s\n" "$(adb shell "getprop ro.build.version.release 2>/dev/null" | tr -d '\r')"
  printf "  权限身份  : %s\n" "$(adb shell id 2>/dev/null | tr -d '\r')"
  printf "  可 self-root: %s\n" "$(adb shell "getprop ro.build.type" 2>/dev/null | tr -d '\r')"
  return 0
}

# ============================================================
# 菜单
# ============================================================
show_menu() {
  printf "\n"
  printf "  ${C_CYAN}╔════════════════════════════════════════╗${C_RST}\n"
  printf "  ${C_CYAN}║${C_RST}   车机解码监控 · 主菜单  v3.5          ${C_CYAN}║${C_RST}\n"
  printf "  ${C_CYAN}╚════════════════════════════════════════╝${C_RST}\n"
  printf "   ${C_OK}1${C_RST}  一键全自动   ${C_DIM}启动 → 盯进度 → 自动取报告${C_RST}\n"
  printf "   ${C_OK}2${C_RST}  只启动采集   ${C_DIM}后台跑，稍后自己取${C_RST}\n"
  printf "   ${C_OK}3${C_RST}  状态体检     ${C_DIM}看有没有中途断掉${C_RST}\n"
  printf "   ${C_OK}4${C_RST}  取报告\n"
  printf "   ${C_OK}5${C_RST}  提前结束并取报告\n"
  printf "   ${C_OK}6${C_RST}  连接检查     ${C_DIM}adb / 无线调试 / root${C_RST}\n"
  printf "   ${C_OK}7${C_RST}  全量抓日志   ${C_DIM}原始日志落手机，花屏按回车打点${C_RST}\n"
  printf "   ${C_OK}8${C_RST}  持续打点     ${C_DIM}回车打点，q 退出；记录车机时间${C_RST}\n"
  printf "   ${C_OK}9${C_RST}  扫描并连接   ${C_DIM}扫描当前网络 IP，提示连接${C_RST}\n"
  printf "   ${C_DIM}0  退出   ·   结果保存到: %s/解码监控结果${C_RST}\n" "$DIR"
  printf "\n"
}

pause_() {
  [ "$INTERACTIVE" -eq 1 ] || return 0
  printf "\n  ${C_DIM}按回车返回菜单...${C_RST}"
  read -r _ || exit 0
}

INTERACTIVE=1
CMD=$1
ARG=$2

if [ -n "$CMD" ]; then
  INTERACTIVE=0
  case "$CMD" in
    1) auto_flow "$ARG"; exit $? ;;
    2) start_only "$ARG"; exit $? ;;
    3) health_check; exit $? ;;
    4) fetch_report; exit $? ;;
    5) stop_early; exit $? ;;
    6) conn_check; exit $? ;;
    7) full_log; exit $? ;;
    8) mark_now; exit $? ;;
    9) scan_connect; exit $? ;;
    *) echo "用法: bash $0 [1-9] [参数]"; exit 1 ;;
  esac
fi

while :; do
  show_menu
  printf "  请选择 [0-9]: "
  read -r CH || exit 0
  case "$CH" in
    1) auto_flow "";  pause_ ;;
    2) start_only ""; pause_ ;;
    3) health_check;  pause_ ;;
    4) fetch_report;  pause_ ;;
    5) stop_early;    pause_ ;;
    6) conn_check;    pause_ ;;
    7) full_log;      pause_ ;;
    8) mark_now ;;
    9) scan_connect;  pause_ ;;
    0|q|Q) printf "\n"; exit 0 ;;
    "") : ;;
    *) warn "无效选项，请输入 0-9" ;;
  esac
done
