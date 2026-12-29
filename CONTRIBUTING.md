# Cómo contribuir

Se aceptan issues y pull requests, **en español**.

1. Si el cambio es grande, abra antes un issue para conversarlo.
2. Haga su rama desde `dev` y abra el pull request **contra `dev`** (`main` es la rama estable).
3. Quien mantiene el proyecto revisa y aprueba todo cambio antes de mezclarlo.

Reglas:

- **Sin dependencias externas**: ni Gradle, ni AndroidX, ni librerías.
- **Sin telemetría ni conexiones nuevas a internet.** La única es «Buscar actualización», y solo al pulsarla.
- **Nunca suba claves**: `keystore/` está en `.gitignore`.
- Los textos de pantalla van de usted y sin marcar género.

Antes de abrir el pull request corra `node tools/probar.mjs` y `node tools/build.mjs`. Si puede, pruebe el APK en un
teléfono con una tele real y cuente con cuál.

Al contribuir acepta que su aporte se publique bajo la licencia GPL-3.0 del proyecto.
