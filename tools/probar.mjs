// Pruebas del protocolo en el PC (Java puro, sin Android).
//   node tools/probar.mjs                        pruebas sin tele
//   node tools/probar.mjs consola <ip> <carpeta> control por consola contra una tele real
import { execFileSync } from "node:child_process";
import { existsSync, mkdirSync, readdirSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const jbr = "C:\\Program Files\\Android\\Android Studio\\jbr";
const home = process.env.JAVA_HOME || (existsSync(jbr) ? jbr : null);
const bin = (n) => (home ? join(home, "bin", n) : n);
const paquete = join("cl", "itatagroup", "control", "protocolo");
const fuentes = [join(root, "app", "src", "main", "java", paquete), join(root, "tools", "java", paquete)].flatMap((d) =>
  readdirSync(d).map((f) => join(d, f)),
);
const clases = join(root, "out", "pruebas");
mkdirSync(clases, { recursive: true });
execFileSync(bin("javac"), ["-encoding", "UTF-8", "--release", "8", "-Xlint:-options", "-d", clases, ...fuentes], { stdio: "inherit" });
const [modo, ...args] = process.argv.slice(2);
const clase = modo === "consola" ? "Consola" : "Pruebas";
execFileSync(bin("java"), ["-ea", "-cp", clases, `cl.itatagroup.control.protocolo.${clase}`, ...args], { stdio: "inherit" });
