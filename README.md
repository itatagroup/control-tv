# Control TV

Control remoto para teles y sticks con Android TV o Google TV, desde un teléfono Android en la misma red Wi-Fi.

- Encuentra sola las teles de la red, o se escribe la dirección IP.
- Flechas, OK (mantener apretado funciona), atrás, inicio, menú, volumen, reproducción y encendido.
- Los botones de volumen del teléfono mueven el de la tele.
- Escribe en los campos de texto de la tele, y la lupa busca lo escrito en YouTube.
- Abre YouTube, Netflix y Prime Video.

No necesita instalar nada en la tele ni activar la depuración: habla con el servicio de control remoto que Android TV
ya trae (el mismo que usa la app de Google). Sin cuentas, sin telemetría y sin servidores: solo la red local.

## Uso

1. Instalar el APK en el teléfono (Android 8 o posterior).
2. Elegir la tele y escribir el código de seis caracteres que aparece en su pantalla. Es una sola vez por teléfono.

## Compilar

`node tools/build.mjs` → `out/control-tv.apk`. Necesita el SDK de Android, un JDK (sirve el de Android Studio) y una
clave propia en `keystore/control.jks` con su contraseña en `keystore/password.txt`:

```
keytool -genkeypair -keystore keystore/control.jks -alias k -keyalg RSA -keysize 3072 -validity 20000 -dname "CN=Control TV"
```

`node tools/probar.mjs` corre las pruebas del protocolo sin tele, y `node tools/probar.mjs consola <ip> <carpeta>`
maneja una tele real desde el PC. Cómo funciona el protocolo: `docs/protocolo.md`.

Licencia GPL-3.0.
