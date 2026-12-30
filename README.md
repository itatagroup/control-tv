# Control TV

Control remoto para el teléfono Android: maneja por Wi-Fi las teles y sticks con Android TV o Google TV y, si el teléfono tiene
emisor infrarrojo, también teles y barras de sonido de las marcas incluidas. Junta en una sola pantalla la tele y el equipo conectado a ella.

- Encuentra sola las teles de la red, o se escribe la dirección IP.
- Flechas, OK (mantener apretado funciona), atrás, inicio, menú, volumen, reproducción y encendido.
- Los botones de volumen del teléfono mueven el de la tele.
- Escribe en los campos de texto de la tele, y la lupa busca lo escrito en YouTube.
- Abre YouTube, Netflix y Prime Video.
- Por infrarrojo: enciende la tele y cambia su volumen, entrada y canales. Trae códigos de 102 marcas de teles y
  44 de barras de sonido, y una guía para dar con el correcto.
- Varias teles y equipos en un mismo lugar, cada uno con su nombre: se elige con un toque a cuál le hablan los botones. En
  «Juntos» usted decide quién lleva las flechas, a cuáles les cambia el volumen y qué se apaga y enciende. Si la tele tiene
  control HDMI (CEC), al encenderla despierta al equipo.
- Si falla el Wi-Fi, puede seguir por Bluetooth (Android 9 o posterior).

No necesita instalar nada en la tele ni activar la depuración: habla con el servicio de control remoto que Android TV
ya trae (el mismo que usa la app de Google); por infrarrojo y Bluetooth hace lo que haría un control o un teclado. Sin cuentas, sin telemetría y sin servidores propios: funciona en la red
local, y sale a internet solo al pulsar «Buscar actualización» (`docs/actualizaciones.md`).

## Uso

1. Bajar el APK del [último release](https://github.com/itatagroup/control-tv/releases/latest) e instalarlo en el teléfono
   (Android 8 o posterior). Cómo comprobar que es el oficial: `docs/verificar.md`.
2. Elegir la tele y escribir el código de seis caracteres que aparece en su pantalla. Es una sola vez por teléfono.
3. Las versiones siguientes se instalan con el botón «Buscar actualización», junto al de encendido.

## Compilar

`node tools/build.mjs` → `out/control-tv.apk`. Necesita el SDK de Android, un JDK (sirve el de Android Studio) y una
clave propia en `keystore/control.jks` con su contraseña en `keystore/password.txt`:

```
keytool -genkeypair -keystore keystore/control.jks -alias k -keyalg RSA -keysize 3072 -validity 20000 -dname "CN=Control TV"
```

`node tools/probar.mjs` corre las pruebas del protocolo y del infrarrojo sin tele, y `node tools/probar.mjs consola <ip> <carpeta>`
maneja una tele real desde el PC. Cómo funciona el protocolo: `docs/protocolo.md`.

Los códigos infrarrojos (`teles.txt` y `barras.txt` en `app/src/main/res/raw/`) salen de [Flipper-IRDB](https://github.com/Lucaslhm/Flipper-IRDB), de
dominio público (CC0), con `node tools/importar-codigos.mjs <carpeta de la base>`.

Para aportar: `CONTRIBUTING.md`. Vulnerabilidades: `SECURITY.md`. Licencia GPL-3.0.
