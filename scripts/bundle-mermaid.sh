#!/usr/bin/env bash
# Makes app/src/main/assets/mermaid/: Mermaid's small build from npm, rewritten for the WebView of older
# tablets, with its licence. Run it only to change the version; what it makes is committed. Needs npm.
set -euo pipefail

version=12.4.1
integrity='sha512-7J/PqHLNKM3ElSIHuhnmGXZ+Qca9OAQVubhKvAD+6Rd+9OM7mdCBPH6uw4/TcmTqRTThIcOxgwl8WEL/WLdDQA=='
esbuild=0.28.2
# The oldest WebView it has to run in. Newer syntax is rewritten; missing functions are in render.html.
target=chrome80

assets="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/assets/mermaid"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

cd "$work"
curl -fsSL -o tiny.tgz "https://registry.npmjs.org/@mermaid-js/tiny/-/tiny-$version.tgz"
actual="sha512-$(openssl dgst -sha512 -binary tiny.tgz | openssl base64 -A)"
if [ "$actual" != "$integrity" ]; then
    echo "The download is not the expected Mermaid $version" >&2
    exit 1
fi
tar xzf tiny.tgz
npm install --silent --no-audit --no-fund --prefix "$work/tools" "esbuild@$esbuild"
"$work/tools/node_modules/.bin/esbuild" package/dist/mermaid.tiny.js \
    --minify --target="$target" --charset=utf8 --legal-comments=inline --outfile=mermaid.js
mkdir -p "$assets"
cp mermaid.js "$assets/mermaid.js"
{
    echo "Mermaid $version (npm: @mermaid-js/tiny), rewritten with esbuild by scripts/bundle-mermaid.sh"
    echo
    cat package/LICENSE
    echo
    cat package/THIRD_PARTY_NOTICES
} > "$assets/LICENSE.txt"
echo "Wrote $assets"
