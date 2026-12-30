# Plan: control universal (Wi-Fi, Bluetooth e infrarrojo)

Pedido (30/12/2026): que la app controle más cosas y no solo por Wi-Fi; encender la tele o el stick con el infrarrojo del
teléfono, y usar también Bluetooth. «La idea es un control universal».

Estado: **H0 hecho el 30/12/2026** (falta la Philips, que está en otra pieza). Sigue H1. Nada construido en la app.

## Decisiones (30/12/2026)

| Pregunta | Respuesta |
|---|---|
| ¿Cómo se organiza? | **Por lugar**: una pantalla junta la tele y el stick; cada botón va al aparato que corresponde. |
| ¿Qué aparatos? | **Solo tele y stick por ahora**. Sonido, cable, aire y otros quedan para después; el diseño no los cierra. |
| ¿De dónde salen los códigos? | **Dentro de la app**, sin internet. Base: [Flipper-IRDB](https://github.com/Lucaslhm/Flipper-IRDB) (CC0). |

## Lo comprobado (30/12/2026)

| Dato | Cómo se supo | Qué implica |
|---|---|---|
| El teléfono de pruebas (Android 16) emite infrarrojo entre 30 y 56 kHz | Consulta al servicio del sistema | Cubre 36 (Philips RC6), 38 (NEC, Xiaomi) y 40 kHz (Sony) |
| El sistema aceptó un envío de prueba | `transmit` terminó sin error | Falta ver que un aparato responda |
| Ese teléfono tiene habilitado el perfil de control Bluetooth | `bluetooth.profile.hid.device.enabled` = true | Puede intentar presentarse como control; falta emparejarlo |
| La Philips tiene receptor infrarrojo | Aparece en su lista de entradas | Se maneja por infrarrojo |
| El stick va en una tele Sony, con CEC apagado en el stick | Datos HDMI y ajustes del stick | Encender la Sony no despierta hoy al stick |
| El Mi TV Stick carga un controlador infrarrojo con dos tablas `xiaomi-ir` | `/sys/class/remote/amremote` | **No prueba que tenga receptor**: el mismo programa sirve a otros equipos |
| El stick no recibió «bajar volumen» con un código Xiaomi | `getevent` sin eventos, volumen igual | No concluía; H0 confirmó que no recibe infrarrojo |

Límites de Android: el teléfono emite infrarrojo pero **no lo recibe**, así que la app no puede copiar un control. El
infrarrojo no confirma nada: la app no sabe si la tele está encendida. El control Bluetooth funciona solo con la app en
pantalla, desde Android 9, y hay teléfonos que no lo permiten.

## Diseño

**Lugar** → uno o más **aparatos** → cada aparato, una o más **vías**.

| Botón | Va a | Vía |
|---|---|---|
| Encender | Tele y stick | Infrarrojo a la tele; ella despierta al stick por HDMI (CEC) |
| Volumen, silencio, entrada | Tele | Infrarrojo; si no hay, Wi-Fi del stick como hoy |
| Flechas, OK, atrás, inicio, reproducción | Stick | Wi-Fi; si se corta, Bluetooth, o infrarrojo a través de la tele |
| Texto y abrir apps | Stick | Solo Wi-Fi |

- Las teles ya emparejadas pasan solas a ser un lugar cada una: no se vuelve a emparejar. Un teléfono sin infrarrojo ve la
  app como hoy.
- El código infrarrojo va en `cl.itatagroup.control.infrarrojo`, sin nada de Android salvo la clase que emite, para probarlo
  en el PC como `protocolo/`. Protocolos: los que usen las teles de la base, y señal cruda para el resto.
- Una herramienta en `tools/` lee la base en una versión fija y genera un solo archivo en `res/raw`: solo teles y botones
  conocidos, sin repetidos. Queda anotado el commit de origen.
- `transmit` bloquea y admite menos de 2 segundos por envío: va en su propio hilo, y mantener apretado repite envíos cortos.
- Encender suele ser el mismo código que apagar. Si la marca tiene códigos separados se usan esos; si no, la app **no dice** si
  quedó encendida. Encender tele y stick juntos puede cruzarlos: siempre hay también un botón para cada uno.
- Permisos nuevos: `TRANSMIT_IR` (no pregunta) y `BLUETOOTH_CONNECT` (se pide solo al agregar Bluetooth). El emisor se declara
  opcional, para que la app se instale igual en teléfonos sin él.

## Hitos

Cada uno pasa su propio control de calidad antes de empezar el siguiente.

### H0 — Probar las vías con aparatos reales (HECHO el 30/12/2026, sin la Philips)

| Aparato | Vía | Resultado |
|---|---|---|
| Sony | Infrarrojo: volumen (SIRC 12 bits, dirección 1, órdenes 18 y 19) | **Sí** |
| Sony | Infrarrojo: encendido que alterna (orden 21) | **Sí**, apaga y enciende |
| Sony | Infrarrojo: encender y apagar por separado (46 y 47) | Sin respuesta en un intento, pero sin comprobar la puntería: repetir en H1 |
| Stick | Infrarrojo directo | **No**: doce ráfagas a 5 cm y el contador de su receptor siguió en 0 |
| Stick despierto | Bluetooth clásico, el teléfono como teclado y control | **Sí**: flechas y volumen llegaron |
| Stick dormido | Bluetooth clásico | **No** lo despierta: OK, encendido y reconectar, sin respuesta |
| Stick dormido | Encender la Sony, CEC apagado en el stick | **No** |
| Stick dormido | Encender la Sony, CEC activado en el stick | **Sí, 2 de 2**: volvió al Wi-Fi en 16 y 10 segundos, sin reiniciarse |
| Stick despierto | Flechas infrarrojas a la Sony, que las pasa por CEC | **Sí**, las cuatro direcciones |
| Philips | Infrarrojo | **Pendiente**: está en otra pieza |

**Vía elegida para encender el stick: infrarrojo a la tele y CEC.** El stick necesita `hdmi_control_enabled` en 1 (venía en 0):
`adb shell settings put global hdmi_control_enabled 1`; se revierte con 0. Quien use la app lo activa en los ajustes del
stick, y la tele tiene que admitir CEC: la app debe explicarlo al armar el lugar.

Lo que cambia para los hitos siguientes:

- **La puntería importa**: con la Sony, el mismo código falló y funcionó según la posición del teléfono. Al agregar una tele, la
  app manda primero volumen repetido para encontrar la posición, y solo después prueba el encendido. Un «no reaccionó» no
  descarta el código a la primera.
- Apagar la Sony **no durmió** al stick: hubo que dormirlo aparte.
- El Bluetooth pide aceptar el permiso en el teléfono y el emparejamiento en los dos equipos. Como la tele ya pasa las
  flechas por CEC, en H3 hay que decidir si todavía vale la pena.
- Sin probar: volver tras varias horas dormido, y Bluetooth de bajo consumo, que es el que usa el control original.

### H1 — Motor infrarrojo y códigos

**Hecho**: `node tools/probar.mjs` compara cada protocolo con señales reales grabadas en la base; el archivo de códigos se
genera con un comando; la Sony y la Philips responden a encender, volumen, silencio y entrada.
**Control de calidad**: cada botón diez veces por tele, a distancia normal, contando fallos; mantener apretado el volumen.
**No incluye**: cambios en la pantalla de hoy.

### H2 — Lugares y agregar una tele por infrarrojo

Agregar: elegir marca, apuntar, probar un código y responder «¿Reaccionó la tele?» hasta dar con el correcto.
**Hecho**: desde cero se agrega una tele por infrarrojo; un lugar con Sony y stick manda el volumen a la tele y las flechas
al stick sin cambiar de pantalla.
**Control de calidad**: actualizar desde la 0.2.3 sin perder emparejamientos; teléfono sin infrarrojo; Wi-Fi cortado (la tele
sigue respondiendo por infrarrojo); marca sin código que sirva; borrar un aparato y un lugar.
**No incluye**: Bluetooth ni encender el stick.

### H3 — Bluetooth y encender el stick

Según H0: encender va por infrarrojo a la tele y CEC. Bluetooth sirve con el stick despierto, no para despertarlo.
**Hecho**: con el Wi-Fi del teléfono apagado las flechas siguen funcionando, y «Encender» deja tele y stick listos.
**Control de calidad**: permiso negado, Bluetooth apagado, salir de la app y volver, otro teléfono ya emparejado, cambio de vía a
mitad de uso.

### H4 — Publicar la 0.3.0

`README.md`, `docs/protocolo.md` y la página de descarga con lo nuevo y los permisos; release firmado.
**Hecho**: la 0.2.3 instalada se actualiza con su propio botón. **Necesita el visto bueno para publicar.**

## Después, sin fecha

Barras de sonido, decodificador, proyector, ventilador; aire acondicionado (cada pulsación manda el estado completo y cada marca
es distinta); importar archivos `.ir`.
