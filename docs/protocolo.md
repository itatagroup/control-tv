# Protocolo de control (Android TV Remote v2)

Google no lo documenta. Esto es lo que la app usa, comprobado contra un Mi TV Stick (Android 10, servicio 5.2).
Todo va por TLS con certificado de cliente; cada mensaje es protobuf precedido de su largo (varint).

- **Descubrimiento**: mDNS, `_androidtvremote2._tcp`.
- **Emparejamiento**, puerto 6467 (`Emparejador`): pedido, opciones y configuración; la tele muestra seis caracteres
  hexadecimales. La respuesta es SHA-256 de las claves públicas de ambos más los dos últimos bytes del código; el
  primer byte del código tiene que ser igual al primero del resultado, y así se detecta un código mal escrito.
- **Control**, puerto 6466 (`Conexion`): la tele reconoce al teléfono por su certificado. La app guarda la huella del
  de la tele al emparejar y no se conecta a otra que responda en su lugar.
- La tele manda un latido cada 5 s. Sin latidos por 16 s, se da por caída y se reconecta.

## Trampas

- Un enlace que la tele no sabe abrir **corta la conexión** (`market://` en el Mi TV Stick). Por eso solo hay
  botones para enlaces probados; una app sin enlaces propios se abre desde el inicio de la tele.
- El Mi TV Stick **corta el Wi-Fi al apagarse** (visto el 29/12/2026): los tres puertos se cierran y no responde a
  Wake-on-LAN. Solo vuelve desenchufándolo. Por eso apagar pide confirmación.
  Lo mismo pasa si se duerme solo: ese equipo trae `secure sleep_timeout` en 1800000 (30 minutos).
  Se evita con `adb shell settings put secure sleep_timeout -1`; se revierte con el valor anterior.
- YouTube usa su teclado en pantalla y no recibe texto: se le abre la búsqueda por enlace.
- El Mi TV Stick no siempre dice que no conoce al teléfono: a veces acepta el saludo TLS y cuelga (`Motivo.COLGO`). Tres
  seguidas se toman como eso y se ofrece emparejar.
- Con TLS 1.3 el rechazo de un teléfono no emparejado llega en la primera lectura, no al conectar.
