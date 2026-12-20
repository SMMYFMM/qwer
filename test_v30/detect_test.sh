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

detect_ifaces
