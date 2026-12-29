# Política de seguridad

**No abra un issue público.** Use «Report a vulnerability» en la pestaña *Security* de este repositorio (reporte
privado): qué encontró, cómo reproducirlo y en qué versión (`version.json`).

En alcance:

- El código de la app, el emparejamiento con la tele y la comprobación de su certificado (`app/`).
- La búsqueda de actualización: que se pueda instalar algo sin firma válida del manifiesto, sin el SHA-256 correcto o
  sin la confirmación de Android, o que la app salga a internet sin que se lo pidan.
- La compilación, la firma y la publicación (`tools/`, `scripts/`).

Fuera de alcance: vulnerabilidades de Android, de la tele o de las apps que se abren en ella.
