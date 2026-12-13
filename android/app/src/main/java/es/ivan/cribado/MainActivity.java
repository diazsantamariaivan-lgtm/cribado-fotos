package es.ivan.cribado;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Size;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Carcasa de la app «Cribado de fotos».
 * La app de verdad (pantallas y lógica) se carga desde GitHub Pages, así se actualiza sola.
 * Esta carcasa solo añade lo que el navegador no permite: leer la galería y mandar fotos a la papelera.
 */
public class MainActivity extends Activity {

    static final String URL_APP = "https://diazsantamariaivan-lgtm.github.io/cribado-fotos/";
    static final String HOST_APP = "diazsantamariaivan-lgtm.github.io";
    static final String URL_RESERVA = "file:///android_asset/index.html";
    /** Sube este número cuando cambie lo que la carcasa ofrece a la web. */
    static final int VERSION_PUENTE = 1;

    static final int REQ_PERMISO = 1;
    static final int REQ_PAPELERA = 2;
    static final int REQ_ARCHIVOS = 3;

    private WebView web;
    private String idPermiso;
    private String idPapelera;
    private ValueCallback<Uri[]> callbackArchivos;
    private boolean usandoReserva = false;

    @Override
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        web = new WebView(this);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setCacheMode(hayInternet() ? WebSettings.LOAD_DEFAULT : WebSettings.LOAD_CACHE_ELSE_NETWORK);

        web.addJavascriptInterface(new Puente(), "Galeria");
        web.setWebViewClient(new Cliente());
        web.setWebChromeClient(new Chrome());

        if (estado != null) web.restoreState(estado);
        else web.loadUrl(URL_APP);
    }

    @Override
    protected void onSaveInstanceState(Bundle salida) {
        super.onSaveInstanceState(salida);
        web.saveState(salida);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        web.evaluateJavascript("(window.atras && window.atras()) ? 1 : 0", valor -> {
            if (!"1".equals(valor)) {
                if (web.canGoBack()) web.goBack();
                else finish();
            }
        });
    }

    private boolean hayInternet() {
        try {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            return true;
        }
    }

    /** Devuelve una respuesta a la web: window.__galeriaResp(id, objeto) */
    private void responder(String id, JSONObject datos) {
        if (id == null) return;
        final String js = "window.__galeriaResp && window.__galeriaResp(" + JSONObject.quote(id) + "," + datos.toString() + ")";
        runOnUiThread(() -> web.evaluateJavascript(js, null));
    }

    private static JSONObject ok(boolean ok, String error) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", ok);
            if (error != null) o.put("error", error);
        } catch (Exception ignored) { }
        return o;
    }

    private String permisoFotos() {
        return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    private boolean tienePermiso() {
        return checkSelfPermission(permisoFotos()) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] permisos, int[] resultados) {
        super.onRequestPermissionsResult(req, permisos, resultados);
        if (req == REQ_PERMISO) {
            String id = idPermiso;
            idPermiso = null;
            responder(id, ok(tienePermiso(), null));
        }
    }

    @Override
    protected void onActivityResult(int req, int resultado, Intent datos) {
        super.onActivityResult(req, resultado, datos);
        if (req == REQ_PAPELERA) {
            String id = idPapelera;
            idPapelera = null;
            responder(id, ok(resultado == RESULT_OK, null));
        } else if (req == REQ_ARCHIVOS && callbackArchivos != null) {
            Uri[] uris = null;
            if (resultado == RESULT_OK && datos != null) {
                if (datos.getClipData() != null) {
                    int n = datos.getClipData().getItemCount();
                    uris = new Uri[n];
                    for (int i = 0; i < n; i++) uris[i] = datos.getClipData().getItemAt(i).getUri();
                } else if (datos.getData() != null) {
                    uris = new Uri[]{datos.getData()};
                }
            }
            callbackArchivos.onReceiveValue(uris);
            callbackArchivos = null;
        }
    }

    private Uri uriFoto(long id) {
        return ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
    }

    /** Miniatura de 512 px de ancho para analizar (mucho más rápido que abrir la foto entera). */
    private byte[] miniatura(long id) throws Exception {
        ContentResolver cr = getContentResolver();
        Uri uri = uriFoto(id);
        Bitmap b;
        if (Build.VERSION.SDK_INT >= 29) {
            b = cr.loadThumbnail(uri, new Size(640, 640), null);
        } else {
            BitmapFactory.Options op = new BitmapFactory.Options();
            op.inJustDecodeBounds = true;
            try (InputStream in = cr.openInputStream(uri)) { BitmapFactory.decodeStream(in, null, op); }
            int lado = Math.max(op.outWidth, op.outHeight), muestra = 1;
            while (lado / (muestra * 2) >= 640) muestra *= 2;
            BitmapFactory.Options op2 = new BitmapFactory.Options();
            op2.inSampleSize = muestra;
            try (InputStream in = cr.openInputStream(uri)) { b = BitmapFactory.decodeStream(in, null, op2); }
        }
        if (b == null) throw new Exception("sin imagen");
        if (b.getWidth() > 512) {
            int alto = Math.max(1, Math.round(b.getHeight() * 512f / b.getWidth()));
            Bitmap r = Bitmap.createScaledBitmap(b, 512, alto, true);
            if (r != b) b.recycle();
            b = r;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 90, out);
        b.recycle();
        return out.toByteArray();
    }

    private WebResourceResponse respuesta(String mime, InputStream datos, int codigo) {
        Map<String, String> cab = new HashMap<>();
        cab.put("Cache-Control", "no-store");
        cab.put("Access-Control-Allow-Origin", "*");
        return new WebResourceResponse(mime, null, codigo, codigo == 200 ? "OK" : "Not Found", cab,
                datos != null ? datos : new ByteArrayInputStream(new byte[0]));
    }

    /** Sirve las fotos a la web: …/__galeria/mini/ID y …/__galeria/foto/ID */
    private WebResourceResponse servirGaleria(Uri url) {
        try {
            List<String> partes = url.getPathSegments();
            int i = partes.indexOf("__galeria");
            if (i < 0 || partes.size() < i + 3 || !tienePermiso()) return respuesta("text/plain", null, 404);
            String tipo = partes.get(i + 1);
            long id = Long.parseLong(partes.get(i + 2));
            if ("mini".equals(tipo)) {
                return respuesta("image/jpeg", new ByteArrayInputStream(miniatura(id)), 200);
            } else if ("foto".equals(tipo)) {
                Uri uri = uriFoto(id);
                String mime = getContentResolver().getType(uri);
                return respuesta(mime != null ? mime : "image/jpeg", getContentResolver().openInputStream(uri), 200);
            }
        } catch (Exception e) {
            // cae al 404
        }
        return respuesta("text/plain", null, 404);
    }

    private class Cliente extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
            Uri u = req.getUrl();
            if (HOST_APP.equals(u.getHost()) || "file".equals(u.getScheme())) return false;
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, u));
            } catch (ActivityNotFoundException ignored) { }
            return true;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
            Uri u = req.getUrl();
            String ruta = u.getPath();
            boolean nuestro = HOST_APP.equals(u.getHost()) || "file".equals(u.getScheme());
            if (nuestro && ruta != null && ruta.contains("/__galeria/")) return servirGaleria(u);
            return null;
        }

        @Override
        public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError err) {
            // Sin internet y sin copia guardada: se abre la copia que va dentro de la APK
            if (req.isForMainFrame() && !usandoReserva) {
                usandoReserva = true;
                v.loadUrl(URL_RESERVA);
            }
        }
    }

    private class Chrome extends WebChromeClient {
        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
            if (callbackArchivos != null) callbackArchivos.onReceiveValue(null);
            callbackArchivos = cb;
            Intent i = p.createIntent();
            if (p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            try {
                startActivityForResult(i, REQ_ARCHIVOS);
            } catch (ActivityNotFoundException e) {
                callbackArchivos = null;
                return false;
            }
            return true;
        }
    }

    /** Lo que la web puede pedir a la carcasa: window.Galeria.… */
    private class Puente {

        @JavascriptInterface
        public String info() {
            JSONObject o = new JSONObject();
            try {
                o.put("puente", VERSION_PUENTE);
                o.put("android", Build.VERSION.SDK_INT);
                o.put("permiso", tienePermiso());
                o.put("papelera", Build.VERSION.SDK_INT >= 30);
                o.put("reserva", usandoReserva);
            } catch (Exception ignored) { }
            return o.toString();
        }

        @JavascriptInterface
        public void pedirPermiso(String id) {
            runOnUiThread(() -> {
                if (tienePermiso()) {
                    responder(id, ok(true, null));
                } else {
                    idPermiso = id;
                    requestPermissions(new String[]{permisoFotos()}, REQ_PERMISO);
                }
            });
        }

        /** Lista de todas las fotos de la galería (sin las que ya están en la papelera). */
        @JavascriptInterface
        public String listar() {
            JSONArray lista = new JSONArray();
            if (!tienePermiso()) return lista.toString();
            String[] col = Build.VERSION.SDK_INT >= 29
                    ? new String[]{MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.SIZE,
                    MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DATE_MODIFIED, MediaStore.Images.Media.WIDTH,
                    MediaStore.Images.Media.HEIGHT, MediaStore.Images.Media.BUCKET_DISPLAY_NAME, MediaStore.Images.Media.MIME_TYPE,
                    MediaStore.Images.Media.RELATIVE_PATH}
                    : new String[]{MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.SIZE,
                    MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DATE_MODIFIED, MediaStore.Images.Media.WIDTH,
                    MediaStore.Images.Media.HEIGHT, MediaStore.Images.Media.BUCKET_DISPLAY_NAME, MediaStore.Images.Media.MIME_TYPE};
            try (Cursor c = getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, col, null, null,
                    MediaStore.Images.Media.DATE_MODIFIED + " DESC")) {
                if (c == null) return lista.toString();
                while (c.moveToNext()) {
                    JSONObject o = new JSONObject();
                    long tomada = c.isNull(3) ? 0 : c.getLong(3);
                    long modif = c.isNull(4) ? 0 : c.getLong(4) * 1000L;
                    o.put("id", c.getLong(0));
                    o.put("nombre", c.isNull(1) ? "" : c.getString(1));
                    o.put("tam", c.isNull(2) ? 0 : c.getLong(2));
                    o.put("fecha", tomada > 0 ? tomada : modif);
                    o.put("w", c.isNull(5) ? 0 : c.getInt(5));
                    o.put("h", c.isNull(6) ? 0 : c.getInt(6));
                    o.put("album", c.isNull(7) ? "" : c.getString(7));
                    o.put("mime", c.isNull(8) ? "" : c.getString(8));
                    o.put("ruta", col.length > 9 && !c.isNull(9) ? c.getString(9) : "");
                    lista.put(o);
                }
            } catch (Exception e) {
                // devuelve lo que haya
            }
            return lista.toString();
        }

        /** meter=true: manda a la papelera. meter=false: las saca de la papelera (deshacer). Android pide confirmación. */
        @JavascriptInterface
        public void papelera(String id, String idsJson, boolean meter) {
            if (Build.VERSION.SDK_INT < 30) {
                responder(id, ok(false, "Hace falta Android 11 o más nuevo"));
                return;
            }
            try {
                JSONArray ids = new JSONArray(idsJson);
                List<Uri> uris = new ArrayList<>();
                for (int i = 0; i < ids.length(); i++) uris.add(uriFoto(ids.getLong(i)));
                if (uris.isEmpty()) {
                    responder(id, ok(true, null));
                    return;
                }
                PendingIntent pi = MediaStore.createTrashRequest(getContentResolver(), uris, meter);
                runOnUiThread(() -> {
                    try {
                        idPapelera = id;
                        startIntentSenderForResult(pi.getIntentSender(), REQ_PAPELERA, null, 0, 0, 0);
                    } catch (Exception e) {
                        idPapelera = null;
                        responder(id, ok(false, e.getMessage()));
                    }
                });
            } catch (Exception e) {
                responder(id, ok(false, e.getMessage()));
            }
        }

        /** Guarda un archivo (Excel, copia…) en Descargas/Cribado. */
        @JavascriptInterface
        public void guardar(String id, String nombre, String mime, String base64) {
            new Thread(() -> {
                try {
                    byte[] datos = Base64.decode(base64, Base64.DEFAULT);
                    if (Build.VERSION.SDK_INT < 29) {
                        responder(id, ok(false, "Hace falta Android 10 o más nuevo"));
                        return;
                    }
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.DISPLAY_NAME, nombre);
                    v.put(MediaStore.Downloads.MIME_TYPE, mime);
                    v.put(MediaStore.Downloads.RELATIVE_PATH, "Download/Cribado");
                    Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (uri == null) throw new Exception("no se pudo crear el archivo");
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        if (out == null) throw new Exception("no se pudo escribir");
                        out.write(datos);
                    }
                    responder(id, ok(true, null));
                } catch (Exception e) {
                    responder(id, ok(false, e.getMessage()));
                }
            }).start();
        }
    }
}
