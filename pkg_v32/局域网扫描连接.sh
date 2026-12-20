#!/data/data/com.termux/files/usr/bin/bash
# ============================================================
# 局域网扫描并连接车机  v1.1
#
# 适用：手机开热点、车机开热点、同一 WiFi、WLAN 直连都可以。
# 自动识别本机当前的 /24 网段（重启后热点网段变化也能自适应），
# 并发 ping + ARP 找存活设备，
# 再检测 5555 端口（adb 无线调试），列出候选 IP 让用户选择。
# 只发现 1 台设备时：直接回车即可连接。
#
# 用法:
#   bash 局域网扫描连接.sh
# ============================================================

set -u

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

if ! command -v adb >/dev/null 2>&1; then
  err "未找到 adb，请先执行: pkg install android-tools"
  exit 1
fi

TMPBASE="${TMPDIR:-${PREFIX:-/data/data/com.termux/files/usr}/tmp}"
mkdir -p "$TMPBASE" 2>/dev/null
TMP=$(mktemp -d "$TMPBASE/cars.XXXXXX") || { err "无法创建临时目录: $TMPBASE"; exit 1; }
trap 'rm -rf "$TMP"' EXIT

dev_addr() { adb devices 2>/dev/null | awk '/:555[5-7].*device$/{print $1; exit}'; }
CUR_ADDR=$(dev_addr)

# ---------- 基础能力探测 ----------
HAS_TIMEOUT=0
command -v timeout >/dev/null 2>&1 && HAS_TIMEOUT=1

HAS_PING=0
command -v ping >/dev/null 2>&1 && HAS_PING=1

PING_MODE=0
if [ "$HAS_PING" -eq 1 ]; then
  if ping -c 1 -W 1 127.0.0.1 >/dev/null 2>&1; then
    PING_MODE=1
  fi
fi

ping_host() {
  if [ "$PING_MODE" -eq 1 ]; then
    ping -c 1 -W 1 "$1" >/dev/null 2>&1
  elif [ "$HAS_TIMEOUT" -eq 1 ]; then
    timeout 1 ping -c 1 "$1" >/dev/null 2>&1
  else
    ping -c 1 "$1" >/dev/null 2>&1
  fi
}

port5555() {
  local ip="$1"
  if [ "$HAS_TIMEOUT" -eq 1 ]; then
    timeout 1 bash -c "exec 3<>/dev/tcp/$ip/5555" >/dev/null 2>&1 && return 0
  else
    bash -c "exec 3<>/dev/tcp/$ip/5555" >/dev/null 2>&1 && return 0
  fi
  if command -v nc >/dev/null 2>&1; then
    if [ "$HAS_TIMEOUT" -eq 1 ]; then
      timeout 1 nc -z -w 1 "$ip" 5555 >/dev/null 2>&1 && return 0
    else
      nc -z -w 1 "$ip" 5555 >/dev/null 2>&1 && return 0
    fi
  fi
  return 1
}

# ---------- 识别本机 IP / 网关 / 网段 ----------
detect_ifaces() {
  local out="" parsed=""
  if command -v ip >/dev/null 2>&1; then
    out=$(ip -4 addr show 2>/dev/null)
  elif [ -x /system/bin/ip ]; then
    out=$(/system/bin/ip -4 addr show 2>/dev/null)
  elif command -v busybox >/dev/null 2>&1; then
    out=$(busybox ip -4 addr show 2>/dev/null)
  fi
  if [ -n "$out" ]; then
    parsed=$(printf '%s\n' "$out" | awk '
      /^[0-9]+: / { iface=$2; sub(/:$/,"",iface) }
      /inet / {
        split($2,a,"/"); ip=a[1];
        if (ip ~ /^127\./) next;
        if (iface ~ /^(lo|rmnet|ccmni|dummy|tun|sit|ip6tnl)/) next;
        print iface, ip;
      }')
    if [ -n "$parsed" ]; then
      printf '%s\n' "$parsed"
      return 0
    fi
  fi

  local ifc=""
  if command -v ifconfig >/dev/null 2>&1; then
    ifc=$(ifconfig 2>/dev/null)
  elif [ -x /system/bin/ifconfig ]; then
    ifc=$(/system/bin/ifconfig 2>/dev/null)
  fi
  if [ -n "$ifc" ]; then
    parsed=$(printf '%s\n' "$ifc" | awk '
      /^[A-Za-z0-9_.-]+:?[ \t]/ { iface=$1; sub(/:$/,"",iface) }
      /inet (addr:)?[0-9]/ {
        ip=$0; sub(/.*inet (addr:)?/,"",ip); sub(/[ \t].*/,"",ip);
        if (ip ~ /^127\./) next;
        if (iface ~ /^(lo|rmnet|ccmni|dummy|tun|sit|ip6tnl)/) next;
        print iface, ip;
      }')
    if [ -n "$parsed" ]; then
      printf '%s\n' "$parsed"
      return 0
    fi
  fi

  if command -v termux-wifi-connectioninfo >/dev/null 2>&1; then
    local j ip gw got
    j=$(termux-wifi-connectioninfo 2>/dev/null)
    ip=$(printf '%s' "$j" | sed -n 's/.*"ip"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p')
    gw=$(printf '%s' "$j" | sed -n 's/.*"gateway"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p')
    got=0
    if [ -n "$ip" ]; then echo "wlan0 $ip"; got=1; fi
    if [ -n "$gw" ]; then echo "gw $gw"; got=1; fi
    [ "$got" -eq 1 ] && return 0
  fi

  # /proc/net/fib_trie 兜底：手机开热点时也能拿到本机 IP
  local FIB_FILE="${FIB_FILE:-/proc/net/fib_trie}"
  if [ -r "$FIB_FILE" ]; then
    local ips
    ips=$(awk '
      /^[[:space:]]*\|-- [0-9]+\.[0-9]+\.[0-9]+\.[0-9]+/ { ip=$2 }
      /\/32 host LOCAL/ && ip != "" { print ip; ip="" }
    ' "$FIB_FILE" 2>/dev/null | grep -v '^127\.' | sort -u)
    if [ -n "$ips" ]; then
      printf '%s\n' "$ips" | while read -r ip; do echo "net $ip"; done
      return 0
    fi
  fi

  # hostname -I 兜底
  if command -v hostname >/dev/null 2>&1; then
    local ips2
    ips2=$(hostname -I 2>/dev/null | tr ' ' '\n' | grep -E '^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$' | grep -v '^127\.' | sort -u)
    if [ -n "$ips2" ]; then
      printf '%s\n' "$ips2" | while read -r ip; do echo "net $ip"; done
      return 0
    fi
  fi

  local p g
  p=$(getprop dhcp.wlan0.ipaddress 2>/dev/null || /system/bin/getprop dhcp.wlan0.ipaddress 2>/dev/null)
  g=$(getprop dhcp.wlan0.gateway 2>/dev/null || /system/bin/getprop dhcp.wlan0.gateway 2>/dev/null)
  p=$(printf '%s' "$p" | tr -d '\r')
  g=$(printf '%s' "$g" | tr -d '\r')
  [ -n "$p" ] && echo "wlan0 $p"
  [ -n "$g" ] && echo "gw $g"
  return 0
}

get_gateway() {
  local gw=""
  if command -v ip >/dev/null 2>&1; then
    gw=$(ip route show default 2>/dev/null | awk '/default/ {for(i=1;i<=NF;i++) if($i=="via"){print $(i+1); exit}}')
  elif [ -x /system/bin/ip ]; then
    gw=$(/system/bin/ip route show default 2>/dev/null | awk '/default/ {for(i=1;i<=NF;i++) if($i=="via"){print $(i+1); exit}}')
  fi
  if [ -z "$gw" ] && [ -r /proc/net/route ]; then
    local h
    h=$(awk 'NR>1 && $2=="00000000" {print $3; exit}' /proc/net/route 2>/dev/null)
    if [ -n "$h" ] && [ ${#h} -eq 8 ]; then
      gw="$((0x${h:6:2})).$((0x${h:4:2})).$((0x${h:2:2})).$((0x${h:0:2}))"
    fi
  fi
  [ -n "$gw" ] && printf '%s\n' "$gw"
}

: > "$TMP/self"
: > "$TMP/gw"
: > "$TMP/subnets"

detect_ifaces > "$TMP/ifaces" 2>/dev/null
while read -r iface ip; do
  [ -z "$ip" ] && continue
  case "$ip" in
    *.*.*.*) ;;
    *) continue ;;
  esac
  if [ "$iface" = "gw" ]; then
    echo "$ip" >> "$TMP/gw"
  else
    echo "$ip" >> "$TMP/self"
  fi
  echo "${ip%.*}" >> "$TMP/subnets"
done < "$TMP/ifaces"

GW=$(get_gateway)
if [ -n "$GW" ]; then
  GW_BASE="${GW%.*}"
  # 只有网关和已识别网卡在同一网段（或完全没识别到网卡）时才纳入，
  # 避免把移动数据/其它默认路由的网段也扫进去。
  if [ ! -s "$TMP/subnets" ] || grep -qx "$GW_BASE" "$TMP/subnets" 2>/dev/null; then
    echo "$GW" >> "$TMP/gw"
    echo "$GW_BASE" >> "$TMP/subnets"
  fi
fi

sort -u "$TMP/self" -o "$TMP/self" 2>/dev/null
sort -u "$TMP/gw" -o "$TMP/gw" 2>/dev/null
sort -u "$TMP/subnets" -o "$TMP/subnets" 2>/dev/null

if [ ! -s "$TMP/subnets" ]; then
  err "没有检测到可扫描的局域网"
  info "请确认手机已连接 WiFi、手机热点，或车机热点"
  info "如果用的是 WLAN 直连，请确认直连已建立"
  exit 1
fi

printf "\n"
printf "  ${C_CYAN}═══ 扫描当前局域网 ═══${C_RST}\n"
if [ -s "$TMP/self" ]; then
  printf "  本机 IP  : %s\n" "$(tr '\n' ' ' < "$TMP/self" | sed 's/ $//')"
fi
if [ -s "$TMP/gw" ]; then
  printf "  网关     : %s\n" "$(tr '\n' ' ' < "$TMP/gw" | sed 's/ $//')"
fi
printf "  扫描网段 : %s\n" "$(sed 's/$/.0\/24/' "$TMP/subnets" | tr '\n' ' ' | sed 's/ $//')"
[ -n "$CUR_ADDR" ] && printf "  当前连接 : ${C_OK}%s${C_RST}\n" "$CUR_ADDR"
printf "  ${C_DIM}扫描中（约 5–10 秒）...${C_RST}\n"

# ---------- 扫描 ----------
scan_subnet() {
  local base="$1" out="$2"
  : > "$out"
  local i=1 n=0 ip
  if [ "$HAS_PING" -eq 1 ]; then
    while [ "$i" -le 254 ]; do
      ip="$base.$i"
      ( ping_host "$ip" && echo "$ip" >> "$out" ) &
      n=$((n + 1))
      i=$((i + 1))
      [ $((n % 64)) -eq 0 ] && wait
    done
    wait
    if [ -r /proc/net/arp ]; then
      awk -v p="$base." 'index($1,p)==1 && $3=="0x2" {print $1}' /proc/net/arp >> "$out" 2>/dev/null
    fi
  else
    while [ "$i" -le 254 ]; do
      ip="$base.$i"
      ( port5555 "$ip" && echo "$ip" >> "$out" ) &
      n=$((n + 1))
      i=$((i + 1))
      [ $((n % 64)) -eq 0 ] && wait
    done
    wait
  fi
  sort -t. -k1,1n -k2,2n -k3,3n -k4,4n -u "$out" > "$out.s" 2>/dev/null
  mv "$out.s" "$out" 2>/dev/null
}

: > "$TMP/alive_all"
while read -r base; do
  [ -z "$base" ] && continue
  scan_subnet "$base" "$TMP/alive_one"
  cat "$TMP/alive_one" >> "$TMP/alive_all"
done < "$TMP/subnets"

sort -t. -k1,1n -k2,2n -k3,3n -k4,4n -u "$TMP/alive_all" > "$TMP/alive" 2>/dev/null

# 排除本机 IP
if [ -s "$TMP/self" ]; then
  grep -vxFf "$TMP/self" "$TMP/alive" > "$TMP/cand" 2>/dev/null || true
else
  cp "$TMP/alive" "$TMP/cand" 2>/dev/null
fi

# 网关即使不响应 ping 也加入候选（车机开热点时，车机就是网关）
if [ -s "$TMP/gw" ]; then
  while read -r gwip; do
    [ -z "$gwip" ] && continue
    if ! grep -qx "$gwip" "$TMP/cand" 2>/dev/null && ! grep -qx "$gwip" "$TMP/self" 2>/dev/null; then
      echo "$gwip" >> "$TMP/cand"
    fi
  done < "$TMP/gw"
fi

sort -t. -k1,1n -k2,2n -k3,3n -k4,4n -u "$TMP/cand" > "$TMP/cand_s" 2>/dev/null
mv "$TMP/cand_s" "$TMP/cand" 2>/dev/null

# 检测 5555
: > "$TMP/cand_info"
n=0
while read -r ip; do
  [ -z "$ip" ] && continue
  (
    if port5555 "$ip"; then
      echo "$ip 1" >> "$TMP/cand_info"
    else
      echo "$ip 0" >> "$TMP/cand_info"
    fi
  ) &
  n=$((n + 1))
  [ $((n % 32)) -eq 0 ] && wait
done < "$TMP/cand"
wait
sort -t. -k1,1n -k2,2n -k3,3n -k4,4n -u "$TMP/cand_info" > "$TMP/cand_info_s" 2>/dev/null
mv "$TMP/cand_info_s" "$TMP/cand_info" 2>/dev/null

# ---------- 连接 ----------
connect_target() {
  local target="$1" st i
  case "$target" in
    *:*) ;;
    *) target="$target:5555" ;;
  esac
  printf "  正在连接 %s ...\n" "$target"
  adb connect "$target" >/dev/null 2>&1
  for i in 1 2 3 4 5 6 7 8 9 10; do
    sleep 1
    st=$(adb devices 2>/dev/null | awk -v t="$target" '$1==t {print $2; exit}')
    case "$st" in
      device)
        ok "已连接: $target"
        return 0
        ;;
      unauthorized)
        warn "车机未授权，请在车机屏幕上点“允许”（继续等待...）"
        ;;
    esac
  done
  err "连接失败（状态: ${st:-未发现}）"
  info "若该 IP 的 5555 未开放，请确认车机已开启无线调试"
  info "也可手动: adb connect IP:端口"
  return 1
}

show_candidates() {
  local idx=0 ip p tag
  printf "\n  ${C_CYAN}发现设备：${C_RST}\n"
  while read -r ip p; do
    [ -z "$ip" ] && continue
    idx=$((idx + 1))
    tag=""
    [ "$p" = "1" ] && tag="$tag ${C_OK}[5555开放]${C_RST}"
    if [ -s "$TMP/gw" ] && grep -qx "$ip" "$TMP/gw" 2>/dev/null; then
      tag="$tag ${C_CYAN}[网关]${C_RST}"
    fi
    if [ -n "$CUR_ADDR" ] && [ "$ip" = "${CUR_ADDR%:*}" ]; then
      tag="$tag ${C_CYAN}[当前已连接]${C_RST}"
    fi
    printf "  %2d) %-15s%s\n" "$idx" "$ip" "$tag"
  done < "$TMP/cand_info"
  printf "\n"
}

# ---------- 主循环 ----------
while :; do
  if [ ! -s "$TMP/cand_info" ]; then
    printf "  没有扫描到其他设备。\n"
    printf "  可手动输入车机 IP（直接回车重新扫描，q 退出）: "
    read -r ans || ans="q"
    case "$ans" in
      q|Q) exit 1 ;;
      "") continue ;;
      *.*)
        connect_target "$ans" && exit 0
        ;;
      *) warn "输入无效" ;;
    esac
    continue
  fi

  N=$(wc -l < "$TMP/cand_info" 2>/dev/null | tr -d ' ')
  [ -z "$N" ] && N=0

  if [ "$N" -eq 1 ]; then
    ip=$(awk 'NR==1{print $1}' "$TMP/cand_info")
    p=$(awk 'NR==1{print $2}' "$TMP/cand_info")
    tag=""
    [ "$p" = "1" ] && tag=" ${C_OK}[5555开放]${C_RST}"
    if [ -s "$TMP/gw" ] && grep -qx "$ip" "$TMP/gw" 2>/dev/null; then
      tag="$tag ${C_CYAN}[网关]${C_RST}"
    fi
    printf "\n  只发现 1 台设备: %s%s\n" "$ip" "$tag"
    printf "  ${C_OK}直接回车连接${C_RST}（输入 n 取消，r 重新扫描）: "
    read -r ans || ans="n"
    case "$ans" in
      n|N) exit 1 ;;
      r|R) continue ;;
    esac
    if connect_target "$ip"; then exit 0; fi
    printf "  可手动输入车机 IP:端口（直接回车重新扫描，q 退出）: "
    read -r ans || ans="q"
    case "$ans" in
      q|Q) exit 1 ;;
      "") continue ;;
      *.*) connect_target "$ans" && exit 0 ;;
    esac
    continue
  fi

  show_candidates
  printf "  输入编号连接（直接回车重新扫描，q 取消）: "
  read -r ans || ans="q"
  case "$ans" in
    q|Q) exit 1 ;;
    "") continue ;;
  esac

  case "$ans" in
    *[!0-9]*)
      if printf '%s' "$ans" | grep -q '\.'; then
        connect_target "$ans" && exit 0
      else
        warn "输入无效"
      fi
      ;;
    *)
      if [ "$ans" -ge 1 ] && [ "$ans" -le "$N" ]; then
        ip=$(sed -n "${ans}p" "$TMP/cand_info" | awk '{print $1}')
        connect_target "$ip" && exit 0
      else
        warn "编号超出范围"
      fi
      ;;
  esac
done
