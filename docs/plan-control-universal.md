# Plan: control universal (Wi-Fi, Bluetooth e infrarrojo)

Pedido (30/12/2026): que la app controle más cosas y no solo por Wi-Fi; encender la tele o el stick con el infrarrojo del
teléfono, y usar también Bluetooth. «La idea es un control universal».

Estado: **H0 a H7 publicados; la última es la 0.5.0 (30/12/2026)**. Cerrado por ahora. Falta probar en aparatos reales el encendido de
varios a la vez (que el equipo acepte dormir y despertar por Wi-Fi), la Philips por infrarrojo y una barra de sonido.

## Decisiones (30/12/2026)

| Pregunta | Respuesta |
|---|---|
| ¿Cómo se organiza? | **Por lugar**: una pantalla junta la tele y el stick; cada botón va al aparato que corresponde. |
| ¿Qué aparatos? | **Solo tele y stick por ahora**. Sonido, cable, aire y otros quedan para después; el diseño no los cierra. |
| ¿Dónde se agrega cada cosa? | **Todo en «Agregar»** (tele, equipo, Bluetooth, otro lugar), tras probarlo en H2: escondido en «Editar este lugar» no se encontraba. «Editar» queda para cambiar y quitar. |
| ¿Tele y equipo por separado? | **Selector siempre visible**: Juntos, Tele o Equipo. En «Juntos» el volumen es el de la tele (se puede cambiar al del equipo o a los dos) y encender maneja los dos; la primera vez pregunta, porque un equipo dormido puede quedar sin Wi-Fi. |
| ¿Cómo se agrega una tele? | Una pregunta por paso, **con vuelta atrás**, y el encendido al final: al probarlo la tele se apaga y las demás preguntas la necesitan encendida. |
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
| Flechas, OK, atrás, inicio, reproducción | Stick | Wi-Fi; si se corta, Bluetooth |
| Texto y abrir apps | Stick | Solo Wi-Fi |

- Las teles ya emparejadas pasan solas a ser un lugar cada una: no se vuelve a emparejar. Un teléfono sin infrarrojo ve la
  app como hoy.
- El código infrarrojo va en `cl.itatagroup.control.infrarrojo`, sin nada de Android salvo la clase que emite, para probarlo
  en el PC como `protocolo/`. Protocolos: los que usen las teles de la base, y señal cruda para el resto.
- Una herramienta en `tools/` lee la base en una versión fija y genera un solo archivo en `res/raw`: solo teles y botones
  conocidos, sin repetidos. Queda anotado el commit de origen.
- `transmit` bloquea y admite menos de 2 segundos por envío: va en su propio hilo, y mantener apretado repite envíos cortos.
- Encender es el mismo código que apagar: casi ningún control de la base trae los dos por separado, así que se usa solo el que
  alterna y la app **no dice** si la tele quedó encendida. En «Juntos», al equipo se le manda
  dormir o despertar, que no alternan, 1,5 segundos después de la tele. Si uno ya estaba apagado quedan cruzados: se arregla con
  «Tele» o «Equipo».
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

**Resultado (HECHO)**: 13 protocolos y 224 controles de 102 marcas (131 KB), que genera `node tools/importar-codigos.mjs <carpeta>`.
De los protocolos, 9 coinciden con grabaciones reales de la base (948 comparadas); RC5X, SIRC15, SIRC20 y NEC42 no tienen con qué
compararse. En la Sony: 30 de 30 flechas recibidas, medidas por CEC. A más de dos pulsaciones por segundo se perdieron 3 de 16.

- Una pulsación de 360 ms ya cuenta como mantener apretado: el envío reforzado del encendido quedó en 5 mensajes.
- La base trae errores de captura (la entrada con el código de apagar, cuatro flechas iguales): el importador descarta los
  botones que repiten un código sin razón.
- Grabaciones: se separan por silencios de 6 ms o más (Zenith usa 5 ms dentro del mensaje); las de RC5 y NEC se convierten, porque
  repetirlas tal cual parecería otra cosa; Pioneer manda dos mensajes distintos por botón y se deja grabado.

### H2 — Lugares y agregar una tele por infrarrojo

Agregar: elegir marca, apuntar, probar un código y responder «¿Reaccionó la tele?» hasta dar con el correcto.
**Hecho**: desde cero se agrega una tele por infrarrojo; un lugar con Sony y stick manda el volumen a la tele y las flechas
al stick sin cambiar de pantalla.
**Control de calidad**: actualizar desde la 0.2.3 sin perder emparejamientos; teléfono sin infrarrojo; Wi-Fi cortado (la tele
sigue respondiendo por infrarrojo); marca sin código que sirva; borrar un aparato y un lugar.
**No incluye**: Bluetooth ni encender el stick.

**Resultado (HECHO)**: probado en el teléfono y la Sony reales: actualización desde la 0.2.3 sin volver a emparejar, tele agregada con
el asistente, y volumen, silencio y encendido por infrarrojo con las flechas por Wi-Fi.

### H3 — Bluetooth y encender el stick

Según H0: encender va por infrarrojo a la tele y CEC. Bluetooth sirve con el stick despierto, no para despertarlo.
**Hecho**: con el Wi-Fi del teléfono apagado las flechas siguen funcionando, y «Encender» deja tele y stick listos.
**Control de calidad**: permiso negado, Bluetooth apagado, salir de la app y volver, otro teléfono ya emparejado, cambio de vía a
mitad de uso.

**Resultado (HECHO)**: con el Wi-Fi del teléfono cortado pasa sola a Bluetooth en unos 12 segundos y las pulsaciones de prueba
llegaron en orden y sin quedar pegadas; al volver el Wi-Fi lo retoma en 4 segundos. «Encender» apagó y encendió la Sony con el stick de
vuelta en pantalla. En esa prueba el stick no llegó a dormirse; despertarlo dormido es lo medido en H0 (2 de 2).

- Se conecta por Bluetooth solo mientras no hay Wi-Fi: Android permite este uso únicamente con la app en pantalla.
- El equipo se elige en la lista de Android (`CompanionDeviceManager`), que no exige permiso de ubicación ni de búsqueda.
- Pasar las flechas por la tele (CEC) se descartó: cubre menos botones que el Bluetooth y depende de la puntería.

### H4 — Publicar la 0.3.0 (HECHO el 30/12/2026)

`README.md`, `docs/protocolo.md` y la página de descarga con lo nuevo y los permisos; release firmado.
**Hecho**: la 0.2.3 instalada se actualiza con su propio botón (falta confirmarlo en un teléfono).

## Después, sin fecha

Decodificador, proyector, ventilador; aire acondicionado (cada pulsación manda el estado completo y cada marca
es distinta); importar archivos `.ir`.

## Varios aparatos por lugar (30/12/2026: H5 publicado en la 0.4.0)

Tras usar la 0.3.0: «Tele» y «Equipo» no se pueden renombrar, y cada lugar admite solo una tele por infrarrojo y un equipo por Wi-Fi;
un tercer aparato obliga a crear otro lugar.

| Pregunta | Respuesta |
|---|---|
| ¿Cómo se elige entre varios aparatos? | Una fila con el nombre de cada uno, que se desliza si no caben |
| ¿Qué hace «Juntos»? | Se elige quién lleva las flechas, quién el volumen y cuáles se encienden y apagan; parte con una propuesta |

### H5 — Varios aparatos con nombre propio (HECHO el 30/12/2026, en la 0.4.0)

Dos rondas de control de calidad en el emulador, con dos equipos por Wi-Fi y el infrarrojo falsos, sin nada que bloquee ni moleste. Sin
probar en aparatos reales. «Juntos» usa la primera tele y el primer equipo de la fila; se cambian con «Poner antes de…». Un aparato se
puede mover a otro lugar sin emparejar ni repetir la guía.

Un lugar guarda una lista de aparatos, cada uno por infrarrojo o por Wi-Fi (con su Bluetooth de respaldo). La fila muestra «Juntos» y los
nombres. Se renombran, ordenan y quitan desde «Editar este lugar». «Juntos» sigue combinando los mismos dos de antes. De paso, la orden de
encendido pendiente se manda antes de cambiar de lugar o de aparato (hoy se pierde si se cambia antes de 1,5 s).

- **Hecho**: un lugar con 4 aparatos (dos por infrarrojo y dos por Wi-Fi) maneja cada uno por separado; lo guardado en la 0.3.0 pasa sin
  emparejar de nuevo ni repetir la guía de códigos.
- **QA**: actualización desde la 0.2.3 y la 0.3.0; 1, 2, 4 y 8 aparatos; nombres largos y repetidos; pantalla chica con letra grande; cambiar de
  aparato con el Wi-Fi cortado. Incluye lo que quedó sin probar del selector de la 0.3.0.
- **No incluye**: el reparto de «Juntos» ni otras clases de aparato.

### H6 — «Juntos» a medida (HECHO el 30/12/2026, en la 0.5.0)

Cada equipo por Wi-Fi tiene su propia conexión (`Enlace.java`), así que «Juntos» puede hablarles a varios a la vez. El Bluetooth de
respaldo es solo para el que lleva las flechas.

Pantalla para elegir quién lleva las flechas, quién el volumen y cuáles se encienden.

- **Hecho**: con tres aparatos, cada botón llega al elegido y quitar uno deja un reparto válido.
- **QA**: cada combinación contra aparatos falsos; dos equipos por Wi-Fi a la vez, uno sin red; encender, apagar y dos toques seguidos.

### H7 — Barras de sonido por infrarrojo (HECHO el 30/12/2026, en la 0.5.0)

44 marcas. Una barra se suma a un lugar que ya existe, se lleva el volumen de «Juntos» y no entra sola en el encendido: muchas ya se
encienden con la tele, y el botón las dejaría al revés. Sin probar con una barra real.

El catálogo trae solo teles. Se importan los códigos de barras de sonido de la misma base y la guía pregunta qué se agrega.

- **Hecho**: se agrega una barra y «Juntos» le da el volumen. **QA**: el de H1 con las marcas nuevas; una barra real, si hay.
