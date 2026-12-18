#!/system/bin/sh
# ============================================================
# 车机端解码长时间监控 v2.2（全志T7 / CedarX 专用）
#
# v2.2 修复（2026-12-01）：
#   1. logcat 启动加 -T 从"此刻"开始 —— 原来 -f 会先把环形缓冲区里 25 分钟历史
#      整段 dump 进文件，既占空间又把上一次的旧数据混进本次统计。
#   2. logcat 断线重连改为从"上一条已落盘日志的时间戳"续抓 —— 既不丢断开那几秒
#      （花屏现场可能就在里面），也不会像裸 -f 那样重复倒灌历史。
#   3. 曲线/状态写入失败不再静默 —— 磁盘满时置 DISKFAIL，报告里明确写出，
#      并在启动时读一次可用空间，低于 100MB 直接提示。
#
# v2.1 修复（2026-12-01，依据 12-01 12:37 那次实跑数据）：
#   1. 增量扫描改用字节偏移 —— 原来每轮 wc -l 数全文件、tail -n 从尾部推算，
#      日志涨到 68MB 后把 5 秒间隔拖成 110~287 秒，计划 600 秒跑成 857 秒。
#   2. CPU 采样改用 /proc/<pid>/stat 差值 —— 原来每轮 dumpsys cpuinfo
#      在低端车机上单次数秒，是拖慢循环的另一半原因。CPU 从恒为 0 变为真实值。
#
# v2 相比 v1 的关键改进：
#   1. 边采集边写报告 —— 报告从第 1 轮起就存在，随时可被取走
#   2. 增量统计 —— 只扫新增日志行，长时间跑也不拖慢车机
#   3. logcat 守护 —— 日志进程意外退出会自动重启
#   4. 提前结束 —— 生成 STOP 文件即可立即收尾（不必等满时长）
#   5. 状态文件 state.txt —— 随时看跑到哪一步、是否还活着
#   6. 结束后自毁 —— 车机不留残余脚本（数据目录保留供取报告）
#
# 用法: sh 车机端_长时间监控.sh <时长秒> [输出目录] [采样间隔秒]
# 例:   sh 车机端_长时间监控.sh 900 /sdcard/decode_mon 5
# ============================================================

DURATION=${1:-900}
OUTDIR=${2:-/sdcard/decode_mon}
INTERVAL=${3:-5}

mkdir -p "$OUTDIR" 2>/dev/null

LOG="$OUTDIR/full.log"
TS="$OUTDIR/timeseries.csv"
SNAP="$OUTDIR/事件现场.txt"
REPORT="$OUTDIR/报告.txt"
STATE="$OUTDIR/state.txt"
HEART="$OUTDIR/heartbeat"
STOPF="$OUTDIR/STOP"
CHUNK="$OUTDIR/.chunk"

rm -f "$STOPF" "$SNAP" "$CHUNK" 2>/dev/null
: > "$LOG"
echo "elapsed,h264_no_fullframe,ve_timeout,reset,nobuf,iframedrop,bufwarn,bad_slice,cedarc_e,decoder_cpu" > "$TS"

# ---------- 启动日志采集 ----------
# 必须带 -T 从"此刻"开始，否则 logcat 会先把环形缓冲区里的历史全部 dump 出来：
# 实测 13:40 启动却写进了 13:18 起的 25 分钟历史、占了整份日志的 70%，
# 既浪费车机存储，也让统计混进上一次运行的旧数据。
LOGTIM=$(date '+%m-%d %H:%M:%S.000')
logcat -v threadtime -T "$LOGTIM" -f "$LOG" >/dev/null 2>&1 &
LOGPID=$!

START=$(date +%s)
END=$((START + DURATION))

# ---------- 累计计数 ----------
C_NOFULL=0
C_TIMEOUT=0
C_RESET=0
C_NOBUF=0
C_DROP=0
C_BUFWARN=0
C_BADSLICE=0
C_CEDE=0
D_NOFULL=0
D_BADSLICE=0
D_CEDE=0
LASTPOS=0
SNAP_SAVED=0
CPU_MIN=""
CPU_MAX=""
STOPFLAG=0
DISKFAIL=0
AVAIL_KB=$(df -k /sdcard 2>/dev/null | tail -1 | awk '{print $4}')
case "$AVAIL_KB" in ''|*[!0-9]*) AVAIL_KB=0 ;; esac

trap 'STOPFLAG=1' INT TERM

# ---------- 工具函数 ----------
write_state() {
  ELAPSED=$(( $(date +%s) - START ))
  {
    echo "STATUS=$1"
    echo "PID=$$"
    echo "LOGPID=$LOGPID"
    echo "START=$START"
    echo "DURATION=$DURATION"
    echo "INTERVAL=$INTERVAL"
    echo "ELAPSED=$ELAPSED"
    echo "NOW=$(date +%s)"
    echo "NOFULL=$C_NOFULL"
    echo "TIMEOUT=$C_TIMEOUT"
    echo "RESET=$C_RESET"
    echo "NOBUF=$C_NOBUF"
    echo "DROP=$C_DROP"
    echo "BUFWARN=$C_BUFWARN"
    echo "BADSLICE=$C_BADSLICE"
    echo "CEDE=$C_CEDE"
    echo "CPU_MIN=$CPU_MIN"
    echo "CPU_MAX=$CPU_MAX"
    echo "AVAIL_KB=$AVAIL_KB"
    echo "DISKFAIL=$DISKFAIL"
  } > "$STATE" 2>/dev/null
}

# logcat 重连时的续抓起点：取已落盘的最后一行时间戳（threadtime 前 18 个字符）
# 形如 "12-01 13:40:01.000"。取不到合法时间戳就退回"此刻"。
resume_ts() {
  t=$(tail -n 1 "$LOG" 2>/dev/null | cut -c1-18)
  case "$t" in
    [0-9][0-9]-[0-9][0-9]\ [0-9][0-9]:[0-9][0-9]:[0-9][0-9]*)
      echo "$t" ;;
    *)
      date '+%m-%d %H:%M:%S.000' ;;
  esac
}

# 只扫描新增日志字节，避免反复读整份大文件
# 用字节偏移而非行数：wc -l 每轮要读完整份日志，tail -n 还要从文件尾部推算行号，
# 文件涨到几十 MB 后会把 5 秒的采样间隔拖到几分钟，DURATION 也会严重超时。
# 字节偏移是 O(增量)。
scan_inc() {
  CUR=$(stat -c %s "$LOG" 2>/dev/null)
  [ -z "$CUR" ] && CUR=0
  # 文件被截断/重建的兜底：重新从头扫
  if [ "$CUR" -lt "$LASTPOS" ]; then
    LASTPOS=0
  fi
  if [ "$CUR" -le "$LASTPOS" ]; then
    D_NOFULL=0
    D_BADSLICE=0
    D_CEDE=0
    return
  fi

  tail -c +$((LASTPOS + 1)) "$LOG" > "$CHUNK" 2>/dev/null
  LASTPOS=$CUR

  n=$(grep -c 'have no fullFrame' "$CHUNK" 2>/dev/null);                       [ -z "$n" ] && n=0; D_NOFULL=$n; C_NOFULL=$((C_NOFULL + n))
  # 以下四类为"解不过来"硬证据，正则已覆盖镜像里全部真实日志字符串
  n=$(grep -ciE 'wait ve interrupt timeout|wait ve time out|time out to wait decoder|decoder timeOut|mem sync idle bit too long' "$CHUNK" 2>/dev/null); [ -z "$n" ] && n=0; C_TIMEOUT=$((C_TIMEOUT + n))
  n=$(grep -ciE 'resetDecoder|VeReset|VideoEngineReset|deinterlace process failed' "$CHUNK" 2>/dev/null); [ -z "$n" ] && n=0; C_RESET=$((C_RESET + n))
  n=$(grep -ciE 'no free buffer|H264HoldFrameBuffer' "$CHUNK" 2>/dev/null);     [ -z "$n" ] && n=0; C_NOBUF=$((C_NOBUF + n))
  # 合并成一条正则：这三句可能出现在同一行，分开统计会重复计数
  n=$(grep -ciE 'drop the stream|B frame is delayed|need find the I frame' "$CHUNK" 2>/dev/null); [ -z "$n" ] && n=0; C_DROP=$((C_DROP + n))
  n=$(grep -c 'FrameBufferNum is' "$CHUNK" 2>/dev/null);                       [ -z "$n" ] && n=0; C_BUFWARN=$((C_BUFWARN + n))

  # 码流不完整：一帧的第一个 slice 序号不是 0，说明这帧的开头部分没收到。
  # 这是花屏最直接的证据（实测那份 68MB 日志里出现过 3 次、间隔随机），
  # 比其他指标都硬，必须单列。
  n=$(grep -c 'first slice of the frame is not 0' "$CHUNK" 2>/dev/null);      [ -z "$n" ] && n=0; D_BADSLICE=$n; C_BADSLICE=$((C_BADSLICE + n))
  # cedarc 的全部 E 级行数，兜底用：万一出现本脚本没穷举过的新错误串，这里能看见
  n=$(grep -cE ' E cedarc ' "$CHUNK" 2>/dev/null);                            [ -z "$n" ] && n=0; D_CEDE=$n; C_CEDE=$((C_CEDE + n))
}

# 采样解码进程 CPU 占用，结果写入全局变量 CPU
# 不用 dumpsys cpuinfo：在低端车机上它要遍历全部进程算占用，单次可达数秒到十几秒，
# 实测把 5 秒的采样间隔拖成 100 多秒。改读 /proc/<pid>/stat 的 utime+stime 差值，约 1ms。
# 注意调用方式必须是直接写 get_cpu，不能写 CPU=$(get_cpu)：
# 后者在子 shell 里执行，函数内的基线变量会丢，差值永远算不出来（恒为 NA）。
CPUPID=""
CPU_LAST_T=0
CPU_LAST_MS=0
CPU=""

find_decoder_pid() {
  for n in media.codec media.swcodec mediaserver; do
    p=$(pidof "$n" 2>/dev/null | awk '{print $1}')
    [ -n "$p" ] && { echo "$p"; return 0; }
  done
  return 1
}

get_cpu() {
  if [ -z "$CPUPID" ] || [ ! -r "/proc/$CPUPID/stat" ]; then
    CPUPID=$(find_decoder_pid 2>/dev/null)
  fi
  [ -z "$CPUPID" ] && { CPU="NA"; return; }
  T=$(awk '{print $14+$15}' "/proc/$CPUPID/stat" 2>/dev/null)
  case "$T" in ''|*[!0-9]*) CPU="NA"; return ;; esac
  MS=$(awk '{printf "%d", $1*1000}' /proc/uptime 2>/dev/null)
  [ -z "$MS" ] && { CPU="NA"; return; }
  if [ "$CPU_LAST_T" -gt 0 ]; then
    DT=$((T - CPU_LAST_T)); DM=$((MS - CPU_LAST_MS))
    if [ "$DM" -gt 0 ] && [ "$DT" -ge 0 ]; then
      CPU_LAST_T=$T; CPU_LAST_MS=$MS
      # 单核口径：DT 个 tick（10ms）占 DM 毫秒的百分比
      CPU=$(awk -v t="$DT" -v m="$DM" 'BEGIN{printf "%.1f", t*1000/m}')
      return
    fi
  fi
  CPU_LAST_T=$T; CPU_LAST_MS=$MS
  CPU="NA"
}

# 实时刷新报告（每轮都写，保证"随时有报告可拿"）
write_report() {
  MODE=$1
  ELAPSED=$(( $(date +%s) - START ))
  HARD=$((C_TIMEOUT + C_RESET + C_NOBUF + C_DROP))
  {
    echo "=========================================="
    echo "  车机解码监控报告（${MODE}）"
    echo "=========================================="
    echo "状态    : ${MODE}"
    echo "已运行  : ${ELAPSED} 秒 / 计划 ${DURATION} 秒"
    echo "采样间隔: ${INTERVAL} 秒"
    echo ""
    echo "---------- 解码器状态判定 ----------"
    echo "ve中断超时      : ${C_TIMEOUT} 次"
    echo "解码器复位      : ${C_RESET} 次"
    echo "缓冲耗尽        : ${C_NOBUF} 次"
    echo "丢流(I帧缺失)   : ${C_DROP} 次"
    echo "--------------------------------"
    echo "解不过来错误合计: ${HARD} 次"
    echo "取不到完整帧    : ${C_NOFULL} 次（输入侧信号，非解码错误）"
    echo "帧头缺失(slice≠0): ${C_BADSLICE} 次 ← 花屏直接证据"
    echo "缓冲堆积警告    : ${C_BUFWARN} 次"
    echo "cedarc E级合计  : ${C_CEDE} 次（兜底，含上述各类，及未列举的新错误）"
    echo ""
    if [ "$HARD" -eq 0 ] && [ "$C_BADSLICE" -eq 0 ]; then
      echo "【结论】目前未出现任何『解不过来』错误。"
      echo "        解码器扛得住；若有花屏，指向输入数据流，非解码算力。"
    elif [ "$HARD" -eq 0 ]; then
      echo "【结论】没有『解不过来』错误，但有 ${C_BADSLICE} 次帧头缺失（slice 序号≠0）。"
      echo "        这是码流不完整的直接证据：解码器收到的是半截帧，解出来就是花的。"
      echo "        查发送端与传输链路，不在车机解码算力。"
    else
      echo "【结论】检测到 ${HARD} 次『解不过来』相关错误。"
      echo "        解码端确有异常，见『事件现场.txt』。"
    fi
    echo ""
    echo "解码进程CPU     : 最低 ${CPU_MIN:-NA}% / 最高 ${CPU_MAX:-NA}%"
    echo "（个位数通常为硬解正常；长期几十% 可能退化软解）"
    echo "车机剩余空间    : $(awk -v k="$AVAIL_KB" 'BEGIN{printf "%.0f MB", k/1024}')"
    if [ "$AVAIL_KB" -lt 102400 ]; then
      echo "【注意】剩余不足 100MB，长时间采集可能写满，建议先清理车机存储"
    fi
    if [ "$DISKFAIL" -eq 1 ]; then
      echo ""
      echo "【警告】曲线文件写入失败，车机存储已满。"
      echo "        日志可能中断、采样点会缺失，本次数据不完整。"
    fi
    echo "生成时间: $(date '+%Y-%m-%d %H:%M:%S')"
  } > "$REPORT" 2>/dev/null
}

# 首次出现错误时留存现场
save_snap() {
  [ "$SNAP_SAVED" -eq 1 ] && return
  HARD=$((C_TIMEOUT + C_RESET + C_NOBUF + C_DROP))
  # 帧头缺失同样要留现场：它是花屏最直接的证据，而且往往在"解不过来"计数仍为 0 时出现
  [ "$HARD" -eq 0 ] && [ "$C_BADSLICE" -eq 0 ] && return
  ELAPSED=$(( $(date +%s) - START ))
  {
    echo "=== 首次解码错误现场 @ 第 ${ELAPSED} 秒 ==="
    echo "--- 错误关键词命中行（最多30条）---"
    grep -inE 'timeout|reset|no free buffer|H264HoldFrameBuffer|FrameBufferNum is|idle bit too long|B frame is delayed|need find the I frame|first slice of the frame' "$LOG" 2>/dev/null | tail -30
    echo "--- 首次错误前后各40行上下文 ---"
    FIRST_LINE=$(grep -inE 'timeout|reset|no free buffer|H264HoldFrameBuffer|idle bit too long|B frame is delayed|need find the I frame|first slice of the frame' "$LOG" 2>/dev/null | head -1 | cut -d: -f1)
    if [ -n "$FIRST_LINE" ]; then
      S=$((FIRST_LINE - 40)); [ "$S" -lt 1 ] && S=1
      E=$((FIRST_LINE + 40))
      sed -n "${S},${E}p" "$LOG" 2>/dev/null
    fi
  } > "$SNAP" 2>/dev/null
  SNAP_SAVED=1
}

# ---------- 主循环 ----------
write_state "RUNNING"
write_report "运行中"

while :; do
  NOW=$(date +%s)

  [ "$STOPFLAG" -eq 1 ] && break
  [ -f "$STOPF" ] && break
  [ "$NOW" -ge "$END" ] && break

  # logcat 守护：进程没了就重启。
  # 重启不能从"此刻"开始：断开那几秒产生的日志正躺在缓冲区里，从此刻开始等于把它们丢掉，
  # 而花屏现场恰恰可能就在那几秒。改为从上一条已落盘日志的时间戳续抓，
  # 既补齐断开期间的缓冲，又不会像裸 -f 那样把几十分钟历史整段倒灌、把计数冲高。
  if ! kill -0 "$LOGPID" 2>/dev/null; then
    logcat -v threadtime -T "$(resume_ts)" -f "$LOG" >/dev/null 2>&1 &
    LOGPID=$!
  fi

  scan_inc

  get_cpu
  case "$CPU" in
    ''|*[!0-9.]*) : ;;
    *)
      [ -z "$CPU_MIN" ] && CPU_MIN=$CPU
      [ -z "$CPU_MAX" ] && CPU_MAX=$CPU
      awk -v a="$CPU" -v b="$CPU_MIN" 'BEGIN{exit !(a<b)}' && CPU_MIN=$CPU
      awk -v a="$CPU" -v b="$CPU_MAX" 'BEGIN{exit !(a>b)}' && CPU_MAX=$CPU
      ;;
  esac
  # 写失败(通常是车机存储满)要记下来，否则曲线会静默停更、报告却看不出异常
  echo "$((NOW - START)),${C_NOFULL},${C_TIMEOUT},${C_RESET},${C_NOBUF},${C_DROP},${C_BUFWARN},${C_BADSLICE},${C_CEDE},${CPU}" >> "$TS" 2>/dev/null || DISKFAIL=1

  save_snap

  # 每轮刷新报告与状态，保证任何时候取都有结果
  write_state "RUNNING"
  write_report "运行中"
  date +%s > "$HEART"

  sleep "$INTERVAL" 2>/dev/null
done

# ---------- 收尾 ----------
kill "$LOGPID" 2>/dev/null
scan_inc
save_snap

NOW=$(date +%s)
if [ "$NOW" -ge "$END" ]; then
  MODE="已完成"
else
  MODE="提前结束"
fi

write_report "$MODE"
write_state "FINISHED"
echo "DONE" > "$HEART"
rm -f "$CHUNK" 2>/dev/null

# 自毁：数据目录保留供取报告，脚本自身删除
rm -f "$0" 2>/dev/null
exit 0
