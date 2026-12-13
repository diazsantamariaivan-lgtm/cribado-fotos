# Cribado de fotos

Limpia y ordena la galería: aparta fotos borrosas, oscuras, quemadas, repetidas, vacías y pequeñas.

- **App web**: https://diazsantamariaivan-lgtm.github.io/cribado-fotos/ (móvil u ordenador).
- **App Android**: descarga `Cribado.apk` de la release *app-android* e instálala **una sola vez**.
  La APK carga la app desde la web, así que **se actualiza sola** al abrirla.

## Cómo está hecho
- `index.html`: toda la app (pantallas y lógica). Al cambiarlo se publica solo en GitHub Pages (`web.yml`).
- `android/`: la «carcasa» Android. Da acceso a la galería y a la papelera del móvil.
  Solo se recompila si cambia esta carpeta (`apk.yml`).
- La clave de firma **no** está en el repositorio: va en los secretos `KEYSTORE_B64` y `KEYSTORE_PASSWORD`.
