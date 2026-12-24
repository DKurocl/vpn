#!/usr/bin/env bash
# Lets WireGuard answer on UDP 443 and 53 as well as its own port, for networks that block it
# (hotels, offices, some public Wi-Fi). The VPN app tries 443, then 53 when the usual port is silent.
#
# Run once on the Oracle server:   sudo bash alt-ports.sh
# Then, in the Oracle Cloud console: Networking → Virtual cloud networks → your VCN → Security lists
# → Default → Add ingress rules: source 0.0.0.0/0, IP protocol UDP, destination port 443; and again for 53.
set -euo pipefail

[ "$(id -u)" = 0 ] || { echo "Run with sudo."; exit 1; }
interfaces=$(wg show interfaces)
read -r -a tunnels <<< "$interfaces"
[ "${#tunnels[@]}" = 1 ] || { echo "Expected exactly one WireGuard interface." >&2; exit 1; }
IFACE=${tunnels[0]}
PORT=$(wg show "$IFACE" listen-port)
[[ "$PORT" =~ ^[1-9][0-9]*$ ]] && (( PORT <= 65535 )) || { echo "Invalid listen port." >&2; exit 1; }
NIC=$(ip -4 route show default | awk '{for (i=1; i<NF; i++) if ($i=="dev") print $(i+1)}' | sort -u)
[[ -n "$NIC" && "$NIC" != *$'\n'* ]] || { echo "Expected one default IPv4 interface." >&2; exit 1; }
echo "WireGuard $IFACE listens on UDP $PORT; public interface $NIC."

for p in 443 53; do
  [ "$p" != "$PORT" ] || continue
  listeners=$(ss -H -lun "sport = :$p" | awk '$4 !~ /^127\./ && $4 !~ /^\[::1\]/')
  [ -z "$listeners" ] || { echo "UDP $p is already in use. No rules changed." >&2; exit 1; }
done
if ! command -v netfilter-persistent >/dev/null; then
  DEBIAN_FRONTEND=noninteractive apt-get install -y iptables-persistent
fi

for p in 443 53; do
  [ "$p" != "$PORT" ] || continue
  # Redirect incoming UDP $p on the public interface to WireGuard's port.
  iptables -t nat -C PREROUTING -i "$NIC" -p udp --dport "$p" -j REDIRECT --to-ports "$PORT" 2>/dev/null ||
    iptables -t nat -A PREROUTING -i "$NIC" -p udp --dport "$p" -j REDIRECT --to-ports "$PORT"
done
# INPUT sees the destination port after PREROUTING.
iptables -C INPUT -i "$NIC" -p udp --dport "$PORT" -j ACCEPT 2>/dev/null ||
  iptables -I INPUT 1 -i "$NIC" -p udp --dport "$PORT" -j ACCEPT

# Keep the rules after a reboot.
netfilter-persistent save
echo "Done. WireGuard now also answers on UDP 443 and 53 (after the Oracle security list rule)."
