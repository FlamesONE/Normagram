#!/bin/bash
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
brand=$root/docs/brand
app=$root/desktop/Telegram
catalog=$app/Telegram/Images.xcassets
art=$app/Resources/art
icons=$app/Resources/icons
work=$(mktemp -d "$app/.normagram-icons.XXXXXX")
trap 'rm -rf "$work"' EXIT
sed 's/#000000/#FFFFFF/' "$brand/glyph.svg" > "$work/white.svg"
sed 's@<path @<path transform="translate(128 128) scale(.75)" @; s/#000000/#FFFFFF/' "$brand/glyph.svg" > "$work/tray.svg"
render() {
    /usr/bin/sips -s format png -z "$2" "$2" "$1" --out "$3" >/dev/null
}
for size in 16 32 48 64 96 128 256 512 1024; do
    render "$brand/icon.svg" "$size" "$work/$size.png"
done
for size in 16 32 48 64 128 256 512; do
    for scale in 1 2; do
        suffix=""
        if [[ $scale == 2 ]]; then suffix="@2x"; fi
        png="$work/$((size * scale)).png"
        cp "$png" "$art/icon$size$suffix.png"
        if [[ $size != 48 && $size != 64 ]]; then
            cp "$png" "$catalog/Icon.appiconset/icon$size$suffix.png"
            cp "$png" "$catalog/Icon.iconset/icon_${size}x$size$suffix.png"
        fi
    done
done
cp "$work/256.png" "$art/logo_256.png"
cp "$work/256.png" "$art/logo_256_no_margin.png"
cp "$work/1024.png" "$art/icon_round512@2x.png"
for scale in 1 2 3; do
    suffix=""
    if [[ $scale != 1 ]]; then suffix="@${scale}x"; fi
    render "$work/tray.svg" "$((22 * scale))" "$icons/mac_tray_icon$suffix.png"
    render "$work/white.svg" "$((96 * scale))" "$icons/normagram_intro$suffix.png"
    render "$work/tray.svg" "$((35 * scale))" "$icons/intro_qr_plane$suffix.png"
done
/usr/bin/iconutil --convert icns --output "$brand/Icon.icns" "$catalog/Icon.iconset"
