#!/system/bin/sh
# ============================================================
# 车机端解码长时间监控 v2.3（全志T7 / CedarX 专用）
#
# v2.3 修改（2026-12-18）：
#   1. logcat 只抓相关 tag，过滤掉 vehicleHAL / ProtocolThread / RecvThread /
#      McuService / Gnss 等噪声；日志量从约 1200 行/秒降到约 80 行/秒。
#   2. cedarc 默认只抓 W 及以上（first slice 是 E 级，仍会抓到），去掉每秒
#      几百条 D 级 "have no fullFrame" 空转日志；需要 D 级时第 4 个参数传 D。
#   3. 增量读取改用 dd skip + tail，避免 tail -c 在大文件上越读越慢。
#   4. 去掉误导性的 "取不到完整帧" 统计；报告只看 硬错误 / 帧头缺失 / E级。
#   5. 支持手机端打点：手机把车机时间追加到 markers.txt，报告会列出。
#
# v2.2 修复（2026-12-01）：
#   1. logcat 启动加 -T 从"此刻"开始，不把环形缓冲区历史倒灌进文件。
#   2. logcat 断线重连从上一条已落盘日志的时间戳续抓。
#   3. 曲线/状态写入失败不再静默；启动时检查可用空间。
#
# v2.1 修复（2026-12-01）：
#   1. 增量扫描改用字节偏移，不再每轮 wc -l 读全文件。
#   2. CPU 采样改用 /proc/<pid>/stat 差值，不再用 dumpsys cpuinfo。
#
# 用法: sh 车机端_长时间监控.sh <时长秒> [输出目录] [采样间隔秒] [cedarc级别]
# 例:   sh 车机端_长时间监控.sh 1800 /workspace/test_v32/sdcard/decode_mon 5 W
# ============================================================

DURATION=${1:-900}
OUTDIR=${2:-/workspace/test_v32/sdcard/decode_mon}
INTERVAL=${3:-5}
CEDARC_PRIO=${4:-W}
case "$CEDARC_PRIO" in
  V|D|I|W|E|F) ;;
  *) CEDARC_PRIO=W ;;
esac

mkdir -p "$OUTDIR" 2>/dev/null

LOG="$OUTDIR/full.log"
TS="$OUTDIR/timeseries.csv"
SNAP="$OUTDIR/事件现场.txt"
REPORT="$OUTDIR/报告.txt"
STATE="$OUTDIR/state.txt"
HEART="$OUTDIR/heartbeat"
STOPF="$OUTDIR/STOP"
CHUNK="$OUTDIR/.chunk"
MARKERS="$OUTDIR/markers.txt"

rm -f "$STOPF" "$SNAP" "$CHUNK" "$MARKERS" 2>/dev/null
: > "$LOG"
echo "elapsed,ve_timeout,reset,nobuf,iframedrop,bufwarn,bad_slice,cedarc_e,decoder_cpu,car_ctrl,car_vid,car_aud,car_net,car_qbuf" > "$TS"

# ---------- 日志过滤 ----------
# 只保留解码、音频、显示、互联 App、360、系统关键事件。
# cedarc 默认 W：保留 E/W/F（含 first slice E 级），丢掉 D 级空转刷屏。
# 需要看 D 级（包括 have no fullFrame）时把第 4 个参数传 D。
LOGCAT_FILTERS="cedarc:$CEDARC_PRIO OMXNodeInstance:V ACodec:V CCodec:V MediaCodec:V MediaCodecRenderer:V AudioTrack:V APM_AudioPolicyManager:V audio_hw_primary:V AudioControlDsp:I HWComposer:V SurfaceFlinger:V ECSDK:V net.easyconn:V EasyConnectServ:V ActivityManager:V EvsSampleDriver:V EvsManager:W FceSettings:V System.err:V AndroidRuntime:V lmkd:V lowmemorykiller:V ion:V MapperHal:W MediaSessionService:V libVE:V libvdecoder:V libawh264:V libawh265:V chatty:V WifiDisplaySink:V SocketChannelReadTask:W UCar_ControlManager:V UCar_UCarAdapter:V UCar_VideoQueueManager:V UCar_AudioQueueManager-pcm@STREAM_CAST_MUSIC:V UCar_AudioQueueManager-aac@STREAM_CAST_MUSIC:V UCar_AudioQueueManager-pcm@STREAM_NOTIFICATION:V UCar_UibcManager:V UCar_UCarSurfaceView:V UCarDemoActivity:V UCar_AudioPlayerMgr:V UCar_AudioPlayer:V UCar_UCarAudioManager:V EmptyMediaHelper:V PhoneDataListenerImpl:V UCar_TimerManager:W ESDS:W"

# ---------- 启动日志采集 ----------
# 必须带 -T 从"此刻"开始，否则 logcat 会先把环形缓冲区里的历史全部 dump 出来。
LOGTIM=$(date '+%m-%d %H:%M:%S.000')
start_logcat() {
  # 第一次启动前 full.log 已清空；断线重连必须 -a 追加，否则 logcat -f 会截断历史日志。
  if [ "${2:-0}" = "1" ]; then
    logcat -v threadtime -T "$1" -a -f "$LOG" -s $LOGCAT_FILTERS >/dev/null 2>&1 &
  else
    logcat -v threadtime -T "$1" -f "$LOG" -s $LOGCAT_FILTERS >/dev/null 2>&1 &
  fi
  LOGPID=$!
}
start_logcat "$LOGTIM"

START=$(date +%s)
END=$((START + DURATION))

# ---------- 累计计数 ----------
C_TIMEOUT=0
C_RESET=0
C_NOBUF=0
C_DROP=0
C_BUFWARN=0
C_BADSLICE=0
C_CEDE=0
C_CAR_CTRL=0
C_CAR_VID=0
C_CAR_AUD=0
C_CAR_NET=0
C_CAR_QBUF=0
D_BADSLICE=0
D_CEDE=0
LASTPOS=0
SNAP_SAVED=0
CPU_MIN=""
CPU_MAX=""
STOPFLAG=0
DISKFAIL=0
AVAIL_KB=$(df -k /workspace/test_v32/sdcard 2>/dev/null | tail -1 | awk '{print $4}')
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
    echo "CEDARC_PRIO=$CEDARC_PRIO"
    echo "ELAPSED=$ELAPSED"
    echo "NOW=$(date +%s)"
    echo "TIMEOUT=$C_TIMEOUT"
    echo "RESET=$C_RESET"
    echo "NOBUF=$C_NOBUF"
    echo "DROP=$C_DROP"
    echo "BUFWARN=$C_BUFWARN"
    echo "BADSLICE=$C_BADSLICE"
    echo "CEDE=$C_CEDE"
    echo "CAR_CTRL=$C_CAR_CTRL"
    echo "CAR_VID=$C_CAR_VID"
    echo "CAR_AUD=$C_CAR_AUD"
    echo "CAR_NET=$C_CAR_NET"
    echo "CAR_QBUF=$C_CAR_QBUF"
    echo "CPU_MIN=$CPU_MIN"
    echo "CPU_MAX=$CPU_MAX"
    echo "AVAIL_KB=$AVAIL_KB"
    echo "DISKFAIL=$DISKFAIL"
  } > "$STATE" 2>/dev/null
}

# logcat 重连时的续抓起点：取已落盘的最后一行时间戳（threadtime 前 18 个字符）
resume_ts() {
  t=$(tail -n 1 "$LOG" 2>/dev/null | cut -c1-18)
  case "$t" in
    [0-9][0-9]-[0-9][0-9]\ [0-9][0-9]:[0-9][0-9]:[0-9][0-9]*)
      echo "$t" ;;
    *)
      date '+%m-%d %H:%M:%S.000' ;;
  esac
}

# 只扫描新增日志字节。
# 用 dd skip 从字节偏移开始读，再用 tail 去掉块内余量；比 tail -c 在大文件上稳。
BLK=4096
scan_inc() {
  CUR=$(stat -c %s "$LOG" 2>/dev/null)
  [ -z "$CUR" ] && CUR=0
  if [ "$CUR" -lt "$LASTPOS" ]; then
    LASTPOS=0
  fi
  if [ "$CUR" -le "$LASTPOS" ]; then
    D_BADSLICE=0
    D_CEDE=0
    return
  fi

  START_POS=$LASTPOS
  NEW=$((CUR - START_POS))
  SKIP=$((START_POS / BLK))
  REM=$((START_POS % BLK))
  # 只读到本次 stat 的大小，避免 dd 读取期间日志增长造成重复计数。
  dd if="$LOG" bs=$BLK skip=$SKIP 2>/dev/null | tail -c +$((REM + 1)) | head -c "$NEW" > "$CHUNK" 2>/dev/null

  # 只处理到最后一个完整换行，半行留到下次，避免关键词被切在两块之间漏计。
  CHUNK_SIZE=$(wc -c < "$CHUNK" 2>/dev/null | tr -d ' ')
  [ -z "$CHUNK_SIZE" ] && CHUNK_SIZE=0
  KEEP=$CHUNK_SIZE
  if [ "$CHUNK_SIZE" -gt 0 ]; then
    if ! tail -c 1 "$CHUNK" 2>/dev/null | grep -q '^$'; then
      PART=$(tail -n 1 "$CHUNK" 2>/dev/null | wc -c | tr -d ' ')
      [ -z "$PART" ] && PART=0
      KEEP=$((CHUNK_SIZE - PART))
      [ "$KEEP" -lt 0 ] && KEEP=0
      if [ "$KEEP" -eq 0 ]; then
        : > "$CHUNK"
      else
        head -c "$KEEP" "$CHUNK" > "$CHUNK.tmp" 2>/dev/null && mv "$CHUNK.tmp" "$CHUNK"
      fi
    fi
  fi
  LASTPOS=$((START_POS + KEEP))

  # 四类"解不过来"硬证据
  n=$(grep -ciE 'wait ve interrupt timeout|wait ve time out|time out to wait decoder|decoder timeOut|mem sync idle bit too long' "$CHUNK" 2>/dev/null); [ -z "$n" ] && n=0; C_TIMEOUT=$((C_TIMEOUT + n))
  n=$(grep -ciE 'resetDecoder|VeReset|VideoEngineReset|deinterlace process failed' "$CHUNK" 2>/dev/null); [ -z "$n" ] && n=0; C_RESET=$((C_RESET + n))
  n=$(grep -ciE 'no free buffer|H264HoldFrameBuffer' "$CHUNK" 2>/dev/null);     [ -z "$n" ] && n=0; C_NOBUF=$((C_NOBUF + n))
  n=$(grep -ciE 'drop the stream|B frame is delayed|need find the I frame' "$CHUNK" 2>/dev/null); [ -z "$n" ] && n=0; C_DROP=$((C_DROP + n))
  n=$(grep -c 'FrameBufferNum is' "$CHUNK" 2>/dev/null);                       [ -z "$n" ] && n=0; C_BUFWARN=$((C_BUFWARN + n))

  # 码流不完整：一帧的第一个 slice 序号不是 0，说明这帧的开头部分没收到。
  # 这是花屏最直接的证据（E 级，默认 W 级别也能抓到）。
  n=$(grep -c 'first slice of the frame is not 0' "$CHUNK" 2>/dev/null);      [ -z "$n" ] && n=0; D_BADSLICE=$n; C_BADSLICE=$((C_BADSLICE + n))
  # cedarc 的全部 E 级行数，兜底用
  n=$(grep -cE ' E cedarc ' "$CHUNK" 2>/dev/null);                            [ -z "$n" ] && n=0; D_CEDE=$n; C_CEDE=$((C_CEDE + n))

  # CarLink(com.wt.phonelink) 业务日志计数（正常/事件都算，仅用于看趋势）
  n=$(grep -cE ' UCar_(ControlManager|UCarAdapter):' "$CHUNK" 2>/dev/null);     [ -z "$n" ] && n=0; C_CAR_CTRL=$((C_CAR_CTRL + n))
  n=$(grep -c ' UCar_VideoQueueManager:' "$CHUNK" 2>/dev/null);                [ -z "$n" ] && n=0; C_CAR_VID=$((C_CAR_VID + n))
  n=$(grep -cE ' UCar_(AudioQueueManager|AudioPlayer)' "$CHUNK" 2>/dev/null);  [ -z "$n" ] && n=0; C_CAR_AUD=$((C_CAR_AUD + n))
  n=$(grep -cE ' (WifiDisplaySink|SocketChannelReadTask):' "$CHUNK" 2>/dev/null); [ -z "$n" ] && n=0; C_CAR_NET=$((C_CAR_NET + n))
  n=$(grep -c 'UCar_VideoQueueManager: buffer queue size: [1-9]' "$CHUNK" 2>/dev/null); [ -z "$n" ] && n=0; C_CAR_QBUF=$((C_CAR_QBUF + n))
}

# 采样解码进程 CPU 占用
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
  AVAIL_KB=$(df -k /workspace/test_v32/sdcard 2>/dev/null | tail -1 | awk '{print $4}')
  case "$AVAIL_KB" in ''|*[!0-9]*) AVAIL_KB=0 ;; esac
  {
    echo "=========================================="
    echo "  车机解码监控报告（${MODE}）"
    echo "=========================================="
    echo "状态    : ${MODE}"
    echo "已运行  : ${ELAPSED} 秒 / 计划 ${DURATION} 秒"
    echo "采样间隔: ${INTERVAL} 秒"
    echo "日志过滤: 只抓解码/音频/显示/互联/360/系统关键 tag"
    if [ "$CEDARC_PRIO" = "D" ] || [ "$CEDARC_PRIO" = "V" ]; then
      echo "cedarc级: ${CEDARC_PRIO}（含 D 级空转日志，统计时已忽略）"
    else
      echo "cedarc级: ${CEDARC_PRIO}（D 级空转日志不采集）"
    fi
    echo ""
    echo "---------- 解码器状态判定 ----------"
    echo "ve中断超时      : ${C_TIMEOUT} 次"
    echo "解码器复位      : ${C_RESET} 次"
    echo "缓冲耗尽        : ${C_NOBUF} 次"
    echo "丢流(I帧缺失)   : ${C_DROP} 次"
    echo "--------------------------------"
    echo "解不过来错误合计: ${HARD} 次"
    echo "帧头缺失(slice≠0): ${C_BADSLICE} 次 ← 花屏直接证据"
    echo "缓冲堆积警告    : ${C_BUFWARN} 次"
    echo "cedarc E级合计  : ${C_CEDE} 次（兜底，含上述各类）"
    echo ""
    echo "---------- CarLink 相关（com.wt.phonelink）----------"
    echo "控制/心跳       : ${C_CAR_CTRL} 行"
    echo "视频队列        : ${C_CAR_VID} 行（队列非空 ${C_CAR_QBUF} 次）"
    echo "音频队列        : ${C_CAR_AUD} 行"
    echo "投屏/网络       : ${C_CAR_NET} 行"
    echo ""
    if [ "$HARD" -eq 0 ] && [ "$C_BADSLICE" -eq 0 ]; then
      echo "【结论】未出现『解不过来』错误，也未出现帧头缺失。"
      echo "        解码器正常；若卡顿，指向输入码流/手机侧/显示合成。"
      echo "        CarLink 用户重点看上面视频队列非空次数和投屏/网络日志断点。"
    elif [ "$HARD" -eq 0 ]; then
      echo "【结论】没有『解不过来』错误，但有 ${C_BADSLICE} 次帧头缺失（slice 序号≠0）。"
      echo "        这是码流不完整的直接证据：解码器收到半截帧，解出来就是花的。"
      echo "        查发送端、传输链路或 App 拼帧，不在车机解码算力。"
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
    if [ -s "$MARKERS" ]; then
      echo ""
      echo "---------- 卡顿打点记录（车机时间）----------"
      cat "$MARKERS"
    fi
    echo ""
    echo "生成时间: $(date '+%Y-%m-%d %H:%M:%S')"
  } > "$REPORT" 2>/dev/null
}

# 首次出现错误时留存现场
save_snap() {
  [ "$SNAP_SAVED" -eq 1 ] && return
  HARD=$((C_TIMEOUT + C_RESET + C_NOBUF + C_DROP))
  [ "$HARD" -eq 0 ] && [ "$C_BADSLICE" -eq 0 ] && return
  ELAPSED=$(( $(date +%s) - START ))
  # 只取日志尾部做现场快照，避免在 T7 上全量 grep 把采样循环卡住几十秒。
  SNAP_TAIL="$OUTDIR/.snap_tail"
  tail -n 2000 "$LOG" > "$SNAP_TAIL" 2>/dev/null
  {
    echo "=== 首次解码错误现场 @ 第 ${ELAPSED} 秒（最近 2000 行内）==="
    echo "--- 错误关键词命中行（最多30条）---"
    grep -inE 'timeout|reset|no free buffer|H264HoldFrameBuffer|FrameBufferNum is|idle bit too long|B frame is delayed|need find the I frame|first slice of the frame' "$SNAP_TAIL" 2>/dev/null | tail -30
    echo "--- 首次错误前后各40行上下文 ---"
    FIRST_LINE=$(grep -inE 'timeout|reset|no free buffer|H264HoldFrameBuffer|idle bit too long|B frame is delayed|need find the I frame|first slice of the frame' "$SNAP_TAIL" 2>/dev/null | head -1 | cut -d: -f1)
    if [ -n "$FIRST_LINE" ]; then
      S=$((FIRST_LINE - 40)); [ "$S" -lt 1 ] && S=1
      E=$((FIRST_LINE + 40))
      sed -n "${S},${E}p" "$SNAP_TAIL" 2>/dev/null
    fi
  } > "$SNAP" 2>/dev/null
  rm -f "$SNAP_TAIL" 2>/dev/null
  SNAP_SAVED=1
}

# ---------- 主循环 ----------
write_state "RUNNING"
write_report "运行中"
LAST_REPORT=0

while :; do
  NOW=$(date +%s)

  [ "$STOPFLAG" -eq 1 ] && break
  [ -f "$STOPF" ] && break
  [ "$NOW" -ge "$END" ] && break

  if ! kill -0 "$LOGPID" 2>/dev/null; then
    start_logcat "$(resume_ts)" 1
  fi

  scan_inc

  get_cpu
  case "$CPU" in
    ''|*[!0-9.]*) : ;;
    *)
      if [ -z "$CPU_MIN" ]; then
        CPU_MIN=$CPU
        CPU_MAX=$CPU
      else
        CPU_MIN=$(awk -v a="$CPU" -v b="$CPU_MIN" 'BEGIN{print (a<b)?a:b}')
        CPU_MAX=$(awk -v a="$CPU" -v b="$CPU_MAX" 'BEGIN{print (a>b)?a:b}')
      fi
      ;;
  esac
  echo "$((NOW - START)),${C_TIMEOUT},${C_RESET},${C_NOBUF},${C_DROP},${C_BUFWARN},${C_BADSLICE},${C_CEDE},${CPU},${C_CAR_CTRL},${C_CAR_VID},${C_CAR_AUD},${C_CAR_NET},${C_CAR_QBUF}" >> "$TS" 2>/dev/null || DISKFAIL=1

  save_snap

  write_state "RUNNING"
  if [ $((NOW - LAST_REPORT)) -ge 5 ]; then
    write_report "运行中"
    LAST_REPORT=$NOW
  fi
  date +%s > "$HEART"

  sleep "$INTERVAL" 2>/dev/null
done

# ---------- 收尾 ----------
kill "$LOGPID" 2>/dev/null
wait "$LOGPID" 2>/dev/null
sleep 1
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
rm -f "$CHUNK" "$CHUNK.tmp" "$SNAP_TAIL" 2>/dev/null
exit 0
