# AGENTS.md — control-tv

Control remoto Android para Android TV. Java puro, sin Gradle, sin AndroidX y sin dependencias.

- **Idioma**: español en commits, documentación y textos (trato de usted, sin género).
- **Ramas**: `dev` trabaja, `main` es la estable; los cambios entran por pull request a `dev`. Sin workflows ni despliegue.
- **Repo público**: nada de datos personales, direcciones de la red de la casa ni referencias internas.
- **Publicar**: `docs/actualizaciones.md`.
- **Comandos**: `node tools/build.mjs` compila y firma; `node tools/probar.mjs` prueba el protocolo y el infrarrojo;
  `node tools/importar-codigos.mjs <carpeta>` regenera `teles.txt` y `barras.txt` de `res/raw/` (no se editan a mano; el commit de la base va en su cabecera).
- `protocolo/` e `infrarrojo/` no usan nada de Android: así se prueba en el PC. No meterle dependencias de Android.
- Los botones declaran lo que mandan en su `android:tag` (`tecla:<código>` o `app:<enlace>`) del layout.
- **Las claves no se versionan** (`keystore/`). Sin esas claves no se puede actualizar la app ya instalada.
- Antes de agregar un botón `app:`, probar el enlace en una tele real (`docs/protocolo.md`, «Trampas»).
- `tools/build.mjs` viene de `launcher-tv` (`373579f`): un arreglo en uno va también al otro.
- `cl.itatagroup.actualizacion` es copia de `pantalla-tv/android-comun`: un arreglo va a todas las copias.
