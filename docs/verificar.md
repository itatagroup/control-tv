# Verificar un APK descargado

- **Huella**: `Get-FileHash .\control-<versión>.apk` (o `sha256sum`) tiene que dar lo que dice `SHA256SUMS.txt` del release.
- **Firma**: `apksigner verify --print-certs control-<versión>.apk` tiene que mostrar este SHA-256 del certificado:

  `30a97080cb936949ce86c4e89e869633917cf7592923ce51d442f41568ec7e3b`

- **Permisos**: `aapt2 dump permissions control-<versión>.apk` muestra solo `INTERNET` (hablar con la tele y buscar
  actualizaciones), `REQUEST_INSTALL_PACKAGES` (instalar la que se acepte), `TRANSMIT_IR` (el emisor infrarrojo) y
  `BLUETOOTH_CONNECT`, con `BLUETOOTH` y `BLUETOOTH_ADMIN` hasta Android 11 (manejar el equipo cuando no hay Wi-Fi; Android lo
  pregunta recién al agregarlo). No pide ubicación.
- **Compilarlo**: `node tools/build.mjs` en la etiqueta del release, con una clave propia, y comparar el contenido de los
  dos APK salvo `META-INF/`. Puede variar con otra versión de las build-tools o del JDK.
