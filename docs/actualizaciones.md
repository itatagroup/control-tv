# Actualizaciones

La app busca una versión nueva **solo al pulsar «Buscar actualización»**, el botón de arriba junto al de encendido.
Nunca consulta sola. Es la única razón por la que sale a internet y por la que pide `REQUEST_INSTALL_PACKAGES`.

El mecanismo es el mismo de `launcher-tv`, `pantalla-tv` y `canales-tv`; el código (`cl.itatagroup.actualizacion`) es
una copia: un arreglo en uno va también a los otros.

## Qué consulta y qué comprueba

Un GET sin cookies ni identificadores, con User-Agent `ControlTV/<versión>`, a `version.json` y `version.json.sig` del
último release: `https://github.com/itatagroup/control-tv/releases/latest/download/version.json`. Los borradores no cuentan.

Si algo falla no ofrece nada (el motivo queda en `adb logcat -s Actualizador`):

1. Solo HTTPS, también en cada redirección.
2. La firma de `version.json` (ECDSA P-256 + SHA-256) con la clave pública que trae la app (`Actualizador.CLAVE_PUBLICA`).
3. `formato`, `repo` y la entrada `control-android`; `versionCode` mayor que el instalado.
4. La descarga es de los releases de este repositorio, con el tamaño y el SHA-256 exactos.
5. Android muestra su confirmación: nada se instala en silencio. La primera vez hay que permitir «Instalar apps
   desconocidas» para Control TV; la app abre ese ajuste.

## Publicar una versión

1. Subir `versionName` y `versionCode` en `version.json`, mezclar a `dev` y a `main`, y empujar.
2. `powershell -File scripts/publicar.ps1 -Version <versión> -Notas "texto corto"`. Compila, firma el manifiesto y deja
   todo en `dist/publicar/v<versión>/`; imprime el `gh release create … --draft`, no lo ejecuta.
3. Revisar el borrador en GitHub y publicarlo: recién ahí lo ven los teléfonos.

Las claves están en `keystore/` del PC que publica, fuera de git: `control.jks` firma el APK y `actualizaciones.pem`
firma el manifiesto. Sin la primera, Android rechaza la actualización; sin la segunda, la rechaza la app.
