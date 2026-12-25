#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
INSTALL_DIR="${HOME}/.local/share/rufusx"
BIN_DIR="${HOME}/.local/bin"
APP_DIR="${HOME}/.local/share/applications"
ICON_DIR="${HOME}/.local/share/icons/hicolor/scalable/apps"

mkdir -p "${INSTALL_DIR}" "${INSTALL_DIR}/assets/icons" "${BIN_DIR}" "${APP_DIR}" "${ICON_DIR}"
cp -r "${SCRIPT_DIR}/"* "${INSTALL_DIR}/"
if [ -d "${REPO_ROOT}/assets/icons" ]; then
  cp -r "${REPO_ROOT}/assets/icons/"* "${INSTALL_DIR}/assets/icons/"
  [ -f "${REPO_ROOT}/assets/uefi-ntfs.img" ] && cp "${REPO_ROOT}/assets/uefi-ntfs.img" "${INSTALL_DIR}/assets/"
elif [ -d "${SCRIPT_DIR}/assets/icons" ]; then
  cp -r "${SCRIPT_DIR}/assets/icons/"* "${INSTALL_DIR}/assets/icons/"
  [ -f "${SCRIPT_DIR}/assets/uefi-ntfs.img" ] && cp "${SCRIPT_DIR}/assets/uefi-ntfs.img" "${INSTALL_DIR}/assets/"
fi
cp "${INSTALL_DIR}/assets/icons/rufusx.svg" "${ICON_DIR}/rufusx.svg"

cat > "${BIN_DIR}/rufusx" <<EOF
#!/usr/bin/env bash
exec python3 "${INSTALL_DIR}/rufusx.py" "\$@"
EOF
chmod +x "${BIN_DIR}/rufusx" "${INSTALL_DIR}/rufusx.py" "${INSTALL_DIR}/engine/flash_helper.py"

cp "${SCRIPT_DIR}/packaging/io.github.rufusx.RufusX.desktop" "${APP_DIR}/io.github.rufusx.RufusX.desktop"
update-desktop-database "${APP_DIR}" 2>/dev/null || true

echo "Đã cài xong RufusX! Chạy lệnh 'rufusx' hoặc mở từ menu ứng dụng."
