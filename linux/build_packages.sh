#!/usr/bin/env bash
# Đóng gói bản phát hành RufusX Linux: Portable (.tar.gz), Debian/Ubuntu (.deb), và Arch/EndeavourOS (.pkg.tar.zst)
set -euo pipefail

VERSION="${1:-1.0.0}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
OUT_DIR="${REPO_ROOT}/dist/linux"
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "${WORK_DIR}"' EXIT

mkdir -p "${OUT_DIR}"

stage_app_tree() {
  local dest="$1"
  mkdir -p "${dest}/engine" "${dest}/ui" "${dest}/packaging" "${dest}/assets/icons"
  cp "${SCRIPT_DIR}/rufusx.py" "${dest}/"
  cp "${SCRIPT_DIR}/engine/"*.py "${dest}/engine/"
  cp "${SCRIPT_DIR}/ui/style.css" "${dest}/ui/"
  cp "${SCRIPT_DIR}/packaging/io.github.rufusx.RufusX.desktop" "${dest}/packaging/"
  cp "${SCRIPT_DIR}/packaging/io.github.rufusx.RufusX.policy" "${dest}/packaging/"
  cp "${REPO_ROOT}/assets/icons/"* "${dest}/assets/icons/"
  chmod 755 "${dest}/rufusx.py" "${dest}/engine/flash_helper.py"
}

# 1. Gói Portable (.tar.gz) cho mọi bản phân phối Linux
PORTABLE_DIR="${WORK_DIR}/RufusX-v${VERSION}-linux-portable"
stage_app_tree "${PORTABLE_DIR}"
cp "${SCRIPT_DIR}/install.sh" "${PORTABLE_DIR}/install.sh"
cat > "${PORTABLE_DIR}/rufusx-run.sh" <<'EOF'
#!/usr/bin/env bash
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
exec python3 "${DIR}/rufusx.py" "$@"
EOF
chmod 755 "${PORTABLE_DIR}/rufusx-run.sh" "${PORTABLE_DIR}/install.sh"
tar -C "${WORK_DIR}" -czf "${OUT_DIR}/RufusX-v${VERSION}-linux-portable.tar.gz" "RufusX-v${VERSION}-linux-portable"
echo "[OK] Tạo gói Portable: ${OUT_DIR}/RufusX-v${VERSION}-linux-portable.tar.gz"

# 2. Gói Debian / Ubuntu / Linux Mint (.deb) — không phụ thuộc dpkg-deb (dùng tar + ar chuẩn)
if command -v ar >/dev/null 2>&1; then
  DEB_WORK="${WORK_DIR}/deb"
  DEB_DATA="${DEB_WORK}/data"
  DEB_CTRL="${DEB_WORK}/control"
  mkdir -p "${DEB_DATA}/usr/share/rufusx" \
           "${DEB_DATA}/usr/bin" \
           "${DEB_DATA}/usr/share/applications" \
           "${DEB_DATA}/usr/share/polkit-1/actions" \
           "${DEB_DATA}/usr/share/icons/hicolor/scalable/apps" \
           "${DEB_CTRL}"

  stage_app_tree "${DEB_DATA}/usr/share/rufusx"
  cat > "${DEB_DATA}/usr/bin/rufusx" <<'EOF'
#!/usr/bin/env bash
exec python3 /usr/share/rufusx/rufusx.py "$@"
EOF
  chmod 755 "${DEB_DATA}/usr/bin/rufusx"
  cp "${SCRIPT_DIR}/packaging/io.github.rufusx.RufusX.desktop" "${DEB_DATA}/usr/share/applications/"
  cp "${SCRIPT_DIR}/packaging/io.github.rufusx.RufusX.policy" "${DEB_DATA}/usr/share/polkit-1/actions/"
  cp "${REPO_ROOT}/assets/icons/rufusx.svg" "${DEB_DATA}/usr/share/icons/hicolor/scalable/apps/rufusx.svg"

  INSTALLED_KB="$(du -sk "${DEB_DATA}" | cut -f1)"
  cat > "${DEB_CTRL}/control" <<EOF
Package: rufusx
Version: ${VERSION}
Section: utils
Priority: optional
Architecture: all
Installed-Size: ${INSTALLED_KB}
Depends: python3, python3-gi, gir1.2-gtk-4.0, gir1.2-adw-1, polkitd | policykit-1, parted, dosfstools, p7zip-full
Recommends: exfatprogs, ntfs-3g, udisks2, wimtools
Maintainer: RufusX Project <https://github.com/Reno-666/RufusX>
Description: Tạo USB khởi động & cứu hộ máy tính (viết lại từ Rufus cho Linux)
 RufusX hỗ trợ ghi ISO chế độ DD/Raw (có giải nén streaming), chế độ ISO UEFI
 cho Windows kèm autounattend.xml (Rufus 4.16), xác minh SHA-256, định dạng
 cứu USB lỗi phân vùng và quét Bad Blocks.
EOF
  printf '2.0\n' > "${DEB_WORK}/debian-binary"
  tar -C "${DEB_CTRL}" --owner=0 --group=0 -czf "${DEB_WORK}/control.tar.gz" ./control
  tar -C "${DEB_DATA}" --owner=0 --group=0 -czf "${DEB_WORK}/data.tar.gz" ./usr
  rm -f "${OUT_DIR}/RufusX-v${VERSION}-linux-all.deb"
  (cd "${DEB_WORK}" && ar rcs "${OUT_DIR}/RufusX-v${VERSION}-linux-all.deb" debian-binary control.tar.gz data.tar.gz)
  echo "[OK] Tạo gói Debian/Ubuntu: ${OUT_DIR}/RufusX-v${VERSION}-linux-all.deb"
fi

# 3. Gói Arch Linux / EndeavourOS / Manjaro (.pkg.tar.zst) bằng makepkg nếu có
if command -v makepkg >/dev/null 2>&1; then
  ARCH_WORK="${WORK_DIR}/arch"
  mkdir -p "${ARCH_WORK}"
  stage_app_tree "${ARCH_WORK}/src_app"
  cat > "${ARCH_WORK}/PKGBUILD" <<EOF
pkgname=rufusx
pkgver=${VERSION}
pkgrel=1
pkgdesc="Tạo USB khởi động và cứu hộ máy tính (viết lại từ Rufus cho Linux GTK4)"
arch=('any')
url="https://github.com/Reno-666/RufusX"
license=('GPL-3.0-or-later')
depends=('python' 'python-gobject' 'gtk4' 'libadwaita' 'polkit' 'parted' 'dosfstools' '7zip')
optdepends=(
  'exfatprogs: hỗ trợ định dạng exFAT'
  'ntfs-3g: hỗ trợ định dạng NTFS'
  'udisks2: hỗ trợ đẩy USB an toàn'
  'wimlib: tự chia sources/install.wim > 4GB trên FAT32'
)

package() {
  install -dm755 "\${pkgdir}/usr/share/rufusx" "\${pkgdir}/usr/bin" \
    "\${pkgdir}/usr/share/applications" \
    "\${pkgdir}/usr/share/polkit-1/actions" \
    "\${pkgdir}/usr/share/icons/hicolor/scalable/apps"

  cp -r "${ARCH_WORK}/src_app/"* "\${pkgdir}/usr/share/rufusx/"
  printf '#!/usr/bin/env bash\nexec python3 /usr/share/rufusx/rufusx.py "\$@"\n' > "\${pkgdir}/usr/bin/rufusx"
  chmod 755 "\${pkgdir}/usr/bin/rufusx"
  install -m644 "${ARCH_WORK}/src_app/packaging/io.github.rufusx.RufusX.desktop" "\${pkgdir}/usr/share/applications/"
  install -m644 "${ARCH_WORK}/src_app/packaging/io.github.rufusx.RufusX.policy" "\${pkgdir}/usr/share/polkit-1/actions/"
  install -m644 "${ARCH_WORK}/src_app/assets/icons/rufusx.svg" "\${pkgdir}/usr/share/icons/hicolor/scalable/apps/rufusx.svg"
}
EOF
  (cd "${ARCH_WORK}" && PKGDEST="${OUT_DIR}" makepkg -f --nodeps --skipchecksums)
  # Đổi tên rõ phiên bản để đồng bộ tên trên GitHub Release
  for f in "${OUT_DIR}"/rufusx-${VERSION}-1-any.pkg.tar.*; do
    if [ -f "$f" ]; then
      ext="${f##*.pkg.tar.}"
      mv "$f" "${OUT_DIR}/RufusX-v${VERSION}-arch-linux-any.pkg.tar.${ext}"
      echo "[OK] Tạo gói Arch/EndeavourOS: ${OUT_DIR}/RufusX-v${VERSION}-arch-linux-any.pkg.tar.${ext}"
    fi
  done
fi

ls -lh "${OUT_DIR}"
