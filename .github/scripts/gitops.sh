set -euo pipefail

component=$1
sha=$2
[[ "$component" == frontend || "$component" == backend ]] || exit 1
[[ "$sha" =~ ^[0-9a-f]{40}$ ]] || exit 1
file=deploy/values.yaml
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
export GIT_INDEX_FILE="$temp/index"

for attempt in 1 2 3 4 5; do
  git fetch --quiet --no-tags origin refs/heads/main
  head=$(git rev-parse FETCH_HEAD)
  git merge-base --is-ancestor "$sha" "$head"
  if [[ $(git rev-parse "$sha:$component") != $(git rev-parse "$head:$component") ]]; then
    echo "Skipping superseded $component build $sha"
    exit 0
  fi
  git show "$head:$file" > "$temp/original"
  previous=$(ruby -ryaml - "$temp/original" "$temp/updated" "$component" "$sha" <<'RUBY'
original, updated, component, sha = ARGV
text = File.read(original)
docs = YAML.parse_stream(text).children
abort unless docs.size == 1
node = docs.first.root
[component, "image", "tag"].each do |key|
  abort unless node.mapping?
  matches = node.children.each_slice(2).select { |k, _| k.scalar? && k.value == key }
  abort unless matches.size == 1
  node = matches.first.last
end
abort unless node.scalar? && node.value.match?(/\A(?:[0-9a-f]{40})?\z/)
lines = text.lines
line = lines.fetch(node.start_line)
abort unless line.match?(/\A +tag: "(?:[0-9a-f]{40})?" *\n?\z/)
lines[node.start_line] = line.sub(/".*"/, %Q{"#{sha}"})
expected = YAML.safe_load(text)
expected.fetch(component).fetch("image")["tag"] = sha
abort unless YAML.safe_load(lines.join) == expected
File.write(updated, lines.join)
puts node.value
RUBY
)
  if [[ "$previous" == "$sha" ]]; then exit 0; fi
  if [[ -n "$previous" ]]; then
    if git merge-base --is-ancestor "$sha" "$previous"; then exit 0; fi
    git merge-base --is-ancestor "$previous" "$sha"
  fi
  git read-tree "$head"
  blob=$(git hash-object -w "$temp/updated")
  git update-index --cacheinfo "100644,$blob,$file"
  [[ $(git diff --cached --name-only "$head") == "$file" ]] || exit 1
  commit=$(git commit-tree "$(git write-tree)" -p "$head" -m "chore(gitops): $component 이미지 태그를 $sha 로 갱신")
  if git push origin "$commit:refs/heads/main"; then exit 0; fi
  sleep "$attempt"
done
exit 1
