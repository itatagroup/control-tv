// Pruebas en el PC de lo que no depende de Android: el protocolo por Wi-Fi y el infrarrojo.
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
const fuentes = ["protocolo", "infrarrojo"]
  .map((p) => join("cl", "itatagroup", "control", p))
  .flatMap((p) => [join(root, "app", "src", "main", "java", p), join(root, "tools", "java", p)])
  .flatMap((d) => readdirSync(d).map((f) => join(d, f)));
const clases = join(root, "out", "pruebas");
mkdirSync(clases, { recursive: true });
execFileSync(bin("javac"), ["-encoding", "UTF-8", "--release", "8", "-Xlint:-options", "-d", clases, ...fuentes], { stdio: "inherit" });
const [modo, ...args] = process.argv.slice(2);
const correr = (clase, args) =>
  execFileSync(bin("java"), ["-ea", "-cp", clases, `cl.itatagroup.control.${clase}`, ...args], { stdio: "inherit" });
if (modo === "consola") correr("protocolo.Consola", args);
else {
  correr("protocolo.Pruebas", []);
  correr("infrarrojo.Pruebas", ["teles.txt", "barras.txt"].map((f) => join(root, "app", "src", "main", "res", "raw", f)));
}
