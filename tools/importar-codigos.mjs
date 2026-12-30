// Genera teles.txt y barras.txt en app/src/main/res/raw/ con los controles de tele y de barra de sonido de Flipper-IRDB (CC0).
//   git clone --depth 1 https://github.com/Lucaslhm/Flipper-IRDB <carpeta>
//   node tools/importar-codigos.mjs <carpeta>
// Solo entran controles con encendido y volumen, los botones que la app tiene, y sin repetidos.
import { execFileSync } from "node:child_process";
import { readFileSync, readdirSync, statSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const base = process.argv[2];
if (!base) {
  console.error("Uso: node tools/importar-codigos.mjs <carpeta de Flipper-IRDB>");
  process.exit(1);
}
const destino = join(resolve(dirname(fileURLToPath(import.meta.url)), ".."), "app", "src", "main", "res", "raw");

// Tecla de Android → nombres en la base (en minúscula, sin espacios, guiones ni signos), el preferido primero.
const BOTONES = {
  26: ["power", "onoff", "tvpower"],
  24: ["volup", "volumeup", "vol+"],
  25: ["voldn", "voldown", "volumedown", "vol-"],
  164: ["mute", "volumemute"],
  178: ["source", "input", "sources", "inputs", "inputtv"],
  19: ["up", "arrowup", "uparrow", "dpadup", "navup"],
  20: ["down", "arrowdown", "downarrow", "dpaddown", "navdown"],
  21: ["left", "arrowleft", "leftarrow", "dpadleft", "navleft"],
  22: ["right", "arrowright", "rightarrow", "dpadright", "navright"],
  23: ["ok", "enter", "select"],
  4: ["back", "return", "returnback", "backreturn"],
  3: ["home", "smarthub"],
  82: ["menu", "settings"],
  85: ["playpause", "playpa", "play", "pauseplay"],
  89: ["rewind", "rew", "fastrewind", "fastba", "fastback"],
  90: ["fastforward", "fastfwd", "fastfo", "forward", "ff", "fwd"],
  166: ["chnext", "chup", "channelup", "chanup", "prup", "ch+"],
  167: ["chprev", "chdown", "channeldown", "chandown", "prdown", "ch-"],
};
/** En una barra de sonido estos nombres también son el volumen; en una tele podrían ser otra cosa. */
const DE_BARRA = { 24: ["vup", "volplus", "mainup", "plus"], 25: ["vdwn", "volminus", "maindown", "minus"], 178: ["function", "inputsrc"] };
// Carpetas que no son una marca que alguien vaya a buscar.
const FUERA = new Set(["BrandUnknown", "Android", "DU-1301", "FPD", "GuestTek", "Hotels", "Telecontrole"]);
const NOMBRES = { FINLUX: "Finlux", Ffalcon: "FFalcon", MontgomeryWard: "Montgomery Ward", ContinentalEdison: "Continental Edison", AmazonBasics: "Amazon Basics", SkyVue: "SkyVue", Harman_Kardon: "Harman Kardon", PolkAudio: "Polk Audio", DutchOriginals: "Dutch Originals" };
const PROTOCOLOS = new Set(["NEC", "NECext", "NEC42", "Pioneer", "Samsung32", "RC5", "RC5X", "RC6", "SIRC", "SIRC15", "SIRC20", "Kaseikyo", "RCA"]);
/** Entre dos mensajes hay al menos este silencio; dentro de uno, nunca: el mayor de la base es el de Zenith, de 5 ms. */
const PAUSA_US = 6000;
/** Lo mismo que exige Pruebas.java: más largo se toma como mantener apretado. */
const TOPE_US = 400_000;

// Teclas que en algunos controles son de verdad el mismo botón. Cualquier otra repetición es un error de quien grabó.
const FLECHAS = [19, 20, 21, 22], CON_FLECHAS = [24, 25, 166, 167];
const puedenCompartir = (a, b) =>
  (FLECHAS.includes(a) && CON_FLECHAS.includes(b)) || (FLECHAS.includes(b) && CON_FLECHAS.includes(a)) ||
  [[3, 82], [23, 85]].some((p) => p.includes(a) && p.includes(b));

const normal = (n) => n.trim().toLowerCase().replace(/[\s_/&.|]+/g, "").replace(/(?<!^(vol|ch))[-+]/g, "");

function archivos(dir) {
  return readdirSync(dir).sort().flatMap((n) => {
    const p = join(dir, n);
    return statSync(p).isDirectory() ? archivos(p) : n.endsWith(".ir") ? [p] : [];
  });
}

/** «01 02 00 00» → 0x0201 */
const entero = (t) => t.trim().split(/\s+/).reduceRight((v, b) => v * 256 + parseInt(b, 16), 0);

function codigo(s) {
  if (s.type === "parsed") {
    if (!PROTOCOLOS.has(s.protocol)) return null;
    const d = entero(s.address), o = entero(s.command);
    return Number.isInteger(d) && Number.isInteger(o) ? `${s.protocol}:${d.toString(16)}:${o.toString(16)}`.replace(/:[0-9a-f:]+$/, (x) => x.toUpperCase()) : null;
  }
  const d = (s.data ?? "").trim().split(/\s+/).map(Number);
  const hz = Number(s.frequency);
  if (d.length < 11 || d.some((x) => !Number.isInteger(x) || x <= 0) || !(hz >= 30000 && hz <= 57000)) return null;
  const mensajes = [[]];
  d.forEach((x, i) => {
    if (i % 2 && i > 6 && x >= PAUSA_US) mensajes.push([]);
    mensajes.at(-1).push(x); // la pausa va al comienzo del mensaje que sigue
  });
  const conocido = leerRc5(mensajes[0]) ?? leerNec(mensajes[0]);
  // Pioneer manda dos mensajes NEC distintos por botón: ahí hacen falta los dos.
  const otros = mensajes.slice(1).some((m) => m.length > 8 && m.length >= mensajes[0].length && leerNec(m.slice(1)) !== leerNec(mensajes[0]));
  if (conocido && !(conocido.startsWith("NEC") && otros)) return conocido;
  // Quien grabó pudo mantener apretado: quedan hasta tres mensajes, enteros. Hay protocolos que alternan dos distintos.
  const quedan = [];
  let total = 0;
  for (const m of mensajes.slice(0, 3)) {
    const largo = m.reduce((a, b) => a + b, 0);
    if (total + largo > TOPE_US) break;
    total += largo;
    quedan.push(...m);
  }
  if (quedan.length % 2 === 0) quedan.pop(); // termina en pulso
  return quedan.length < 11 ? null : `R:${hz}:${quedan.join(".")}`;
}

/** NEC repite con un mensaje corto especial: mandar la grabación dos veces serían dos pulsaciones. */
function leerNec(us) {
  const cerca = (x, y) => Math.abs(x - y) < y * 0.25;
  if (us.length !== 67 || !cerca(us[0], 9000) || !cerca(us[1], 4500)) return null;
  let v = 0n;
  for (let i = 0; i < 32; i++) {
    const silencio = us[3 + 2 * i];
    if (!cerca(us[2 + 2 * i], 560) || !(cerca(silencio, 560) || cerca(silencio, 1690))) return null;
    if (silencio > 1100) v |= 1n << BigInt(i);
  }
  const [a, na, o, no] = [0n, 8n, 16n, 24n].map((d) => Number((v >> d) & 255n));
  const hex = (n) => n.toString(16).toUpperCase();
  return a + na === 255 && o + no === 255 ? `NEC:${hex(a)}:${hex(o)}` : `NECext:${hex(na * 256 + a)}:${hex(no * 256 + o)}`;
}

/** RC5 lleva un bit que cambia en cada pulsación: repetir la grabación tal cual parecería mantener apretado. */
function leerRc5(us) {
  const medios = [0]; // el primer bit empieza en silencio, que no se graba
  for (const [i, x] of us.entries()) {
    const n = Math.round(x / 889);
    if (n < 1 || n > 2 || Math.abs(x - n * 889) > 250) return null;
    for (let k = 0; k < n; k++) medios.push(i % 2 ? 0 : 1);
  }
  if (medios.length === 27) medios.push(0);
  if (medios.length !== 28) return null;
  let bits = "";
  for (let i = 0; i < 28; i += 2) {
    if (medios[i] === medios[i + 1]) return null;
    bits += medios[i + 1];
  }
  const hex = (b) => parseInt(b, 2).toString(16).toUpperCase();
  return bits[0] === "1" ? `${bits[1] === "1" ? "RC5" : "RC5X"}:${hex(bits.slice(3, 8))}:${hex(bits.slice(8))}` : null;
}

function mando(archivo, masNombres) {
  const senales = new Map();
  let s = {};
  const cerrar = () => {
    if (!s.name) return;
    const c = codigo(s), n = normal(s.name);
    if (c && !senales.has(n)) senales.set(n, c);
  };
  for (const l of readFileSync(archivo, "utf8").split(/\r?\n/)) {
    const m = /^(\w+):\s*(.*)$/.exec(l);
    if (!m) continue;
    if (m[1] === "name") {
      cerrar();
      s = {};
    }
    s[m[1]] = m[2];
  }
  cerrar();
  const r = new Map();
  for (const [tecla, nombres] of Object.entries(BOTONES)) {
    const n = [...nombres, ...(masNombres[tecla] ?? [])].find((x) => senales.has(x));
    if (n) r.set(Number(tecla), senales.get(n));
  }
  const malas = new Set();
  for (const [a, ca] of r) {
    for (const [b, cb] of r) if (a !== b && ca === cb && !puedenCompartir(a, b)) malas.add(a);
  }
  if (malas.has(24) || malas.has(25)) return new Map(); // el volumen es lo que se prueba al agregar: si no es seguro, no sirve
  for (const t of malas) if (t !== 26) r.delete(t); // no se sabe cuál de las dos es; el encendido se comprueba al agregar
  return r;
}

// Un control cuyos códigos están todos en otro más completo de la misma marca no agrega nada: le suma un voto.
const contiene = (a, b) => [...b].every(([t, c]) => a.get(t) === c);
const commit = execFileSync("git", ["-C", base, "rev-parse", "HEAD"], { encoding: "utf8" }).trim();

function generar(carpeta, archivo, masNombres) {
  const marcas = new Map();
  let leidos = 0, sinLoMinimo = 0;
  for (const a of archivos(join(base, carpeta))) {
    const partes = a.slice(join(base, carpeta).length + 1).split(/[\\/]/);
    if (partes.length < 2 || FUERA.has(partes[0])) continue;
    leidos++;
    const m = mando(a, masNombres);
    if (![26, 24, 25].every((t) => m.has(t))) {
      sinLoMinimo++;
      continue;
    }
    const marca = NOMBRES[partes[0]] ?? partes[0];
    if (!marcas.has(marca)) marcas.set(marca, []);
    marcas.get(marca).push({ m, veces: 1 });
  }

  let salida = 0;
  const lineas = [];
  for (const [marca, lista] of [...marcas].sort((a, b) => a[0].localeCompare(b[0], "es"))) {
    lista.sort((a, b) => b.m.size - a.m.size);
    const quedan = [];
    for (const x of lista) {
      const y = quedan.find((q) => contiene(q.m, x.m));
      if (y) y.veces++;
      else quedan.push(x);
    }
    // Votos de cada encendido: el que más controles comparten va primero.
    const votos = new Map();
    for (const x of quedan) votos.set(x.m.get(26), (votos.get(x.m.get(26)) ?? 0) + x.veces);
    quedan.sort((a, b) => votos.get(b.m.get(26)) - votos.get(a.m.get(26)) || b.veces - a.veces || b.m.size - a.m.size);
    for (const x of quedan) {
      lineas.push(`${marca}\t${[...x.m].sort((a, b) => a[0] - b[0]).map(([t, c]) => `${t}=${c}`).join(",")}`);
      salida++;
    }
  }
  writeFileSync(join(destino, archivo), `# Generado por tools/importar-codigos.mjs desde https://github.com/Lucaslhm/Flipper-IRDB (CC0), commit ${commit}\n${lineas.join("\n")}\n`);
  console.log(`${archivo}: ${leidos} controles leídos, ${sinLoMinimo} sin encendido o volumen, ${salida} escritos de ${marcas.size} marcas (${statSync(join(destino, archivo)).size} bytes)`);
}

generar("TVs", "teles.txt", {});
generar("SoundBars", "barras.txt", DE_BARRA);
