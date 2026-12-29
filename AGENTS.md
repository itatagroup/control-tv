# AGENTS.md — control-tv

Control remoto Android para Android TV. Java puro, sin Gradle, sin AndroidX y sin dependencias.

- **Idioma**: español en commits, documentación y textos (trato de usted, sin género).
- **Ramas**: `dev` trabaja. Sin workflows ni despliegue.
- **Comandos**: `node tools/build.mjs` compila y firma; `node tools/probar.mjs` prueba el protocolo.
- `protocolo/` no usa nada de Android: así se prueba en el PC. No meterle dependencias de Android.
- Los botones declaran lo que mandan en su `android:tag` (`tecla:<código>` o `app:<enlace>`) del layout.
- **Las claves no se versionan** (`keystore/`). Sin esa clave no se puede actualizar la app ya instalada.
- Antes de agregar un botón `app:`, probar el enlace en una tele real (`docs/protocolo.md`, «Trampas»).
- `tools/build.mjs` viene de `launcher-tv` (`373579f`): un arreglo en uno va también al otro.
