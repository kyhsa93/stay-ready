set -euo pipefail
component=$1
if [[ "$component" == chart ]]; then component=deploy/stay-ready; fi
before=$2
after=$3
if [[ -n "$before" && "$before" != 0000000000000000000000000000000000000000 ]]; then
  if git diff --quiet "$before" "$after" -- "$component/"; then
    echo "changed=false"
    exit 0
  else
    [[ $? == 1 ]] || exit 1
  fi
fi
echo "changed=true"
