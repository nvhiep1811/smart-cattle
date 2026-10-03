#!/bin/sh
# Daemon/database readiness only. Core still checks PDF detection and fail-closed scan limits.
set -eu
export TZ=UTC LC_ALL=C
timeout 2 clamdscan --config-file=/etc/clamav/clamd.conf --ping=1:1 >/dev/null 2>&1 || exit 1
version=$(timeout 3 clamdscan --config-file=/etc/clamav/clamd.conf --version 2>/dev/null) || exit 1
case "$version" in 'ClamAV '*/*/*) ;; *) exit 1 ;; esac
stamp=${version#*/*/}
# Normalize the daemon's locale-C timestamp for GNU and BusyBox date, without eval.
set -- $stamp
[ "$#" -eq 5 ] || exit 1
case "$2" in
  Jan) month=01;; Feb) month=02;; Mar) month=03;; Apr) month=04;;
  May) month=05;; Jun) month=06;; Jul) month=07;; Aug) month=08;;
  Sep) month=09;; Oct) month=10;; Nov) month=11;; Dec) month=12;;
  *) exit 1;;
esac
loaded=$(date -u -d "$5-$month-$3 $4" +%s 2>/dev/null) || exit 1
now=$(date -u +%s)
age=$((now-loaded))
[ "$age" -ge 0 ] && [ "$age" -le 172800 ]
