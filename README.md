# PocketTV — Convierte un celular Android viejo en un Roku / Smart TV Box

**PocketTV** es una aplicación Android nativa (Kotlin, Android 8.0+) diseñada para transformar un celular viejo conectado a tu televisor en un reproductor estilo **Roku / Android TV**, con **control remoto por Wi-Fi integrado** (sin instalar nada en tu otro teléfono).

## Funciones incluidas

- **Interfaz TV tipo Roku (horizontal, pantalla completa y siempre encendida):**
  - Canales de streaming destacados: **Netflix, Disney+, YouTube, Prime Video, Max, Spotify, Crunchyroll, Paramount+, Pluto TV, Twitch, Plex y VLC**.
  - Detecta automáticamente qué apps están instaladas y, si falta alguna, te lleva directo a Google Play Store con un clic.
  - Sección **Todas las Apps** para abrir cualquier aplicación instalada en el teléfono.
- **Control Remoto por Wi-Fi integrado (QR sin apps extra):**
  - El celular viejo levanta un servidor web ligero en segundo plano (`http://<IP-local>:8080`).
  - Desde tu celular actual solo escaneas el código QR en la TV para usar:
    - Cruceta D-Pad (`▲ ▼ ◀ ▶ OK`), Inicio, Atrás y Recientes.
    - Volumen (`+ / - / Mute`) y controles multimedia (`⏮ ⏯ ⏭`).
    - Botones de acceso rápido a Netflix, Disney+, YouTube, etc.
    - **Enviar enlace (Cast):** pega un link de YouTube o video web y ábrelo directo en la TV.
- **Navegación dentro de Netflix / Disney+ (Accesibilidad opcional):**
  - Incluye un servicio de accesibilidad opcional (`RemoteAccessibilityService`) para volver al inicio, retroceder y navegar dentro de apps externas desde el control Wi-Fi.
- **Modo Launcher (Pantalla principal):**
  - Puedes establecer PocketTV como el Launcher predeterminado del celular viejo para que siempre arranque directo en la interfaz de TV.

---

## Cómo compilar e instalar el APK

### Opción 1: Con Android Studio (en tu PC)
1. Abre **Android Studio** y selecciona **Open** sobre esta carpeta (`pocket-tv`).
2. Espera a que Gradle sincronice las dependencias (usa JDK 17 y Android SDK 34).
3. Conecta el celular viejo por USB con **Depuración USB** activada y presiona **Run ▶**, o genera el archivo APK desde **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
4. El APK se guardará en `app/build/outputs/apk/debug/app-debug.apk`.

### Opción 2: Sin instalar Android Studio (en la nube con GitHub Actions)
Este proyecto ya incluye el flujo automático `.github/workflows/build-apk.yml`:
1. Sube esta carpeta a un repositorio en GitHub.
2. Ve a la pestaña **Actions → Build PocketTV APK → Run workflow**.
3. Al finalizar, descarga el artefacto **`PocketTV-debug-apk`** e instala `app-debug.apk` en el celular viejo.

---

## Configuración recomendada del celular viejo en la TV

1. **Conexión a la TV:**
   - **Mejor opción (compatible con Netflix/Disney+ DRM):** Adaptador **USB-C a HDMI con carga PD** (para celulares con salida de video USB-C Alt Mode / MHL). Así el celular se mantiene cargado mientras da video por HDMI.
   - Si tu celular viejo no tiene salida HDMI por cable, puedes usar un adaptador DisplayLink o transmisión inalámbrica, aunque Netflix/Disney+ suelen restringir video protegido en espejado inalámbrico.
2. **Dentro de PocketTV:**
   - Abre el botón **Control Remoto** en la esquina superior derecha.
   - Activa **Control dentro de Netflix/Disney+** (Accesibilidad) y **Permitir cambio rápido de apps** (Superposición) para cambiar de canal desde tu sofá sin tocar el celular viejo.
   - Opcional: pulsa **Establecer como pantalla principal** para que el celular funcione como un Roku dedicado.

---

## Vista previa interactiva en tu PC (sin compilar)

Si tienes Node.js instalado, puedes probar ahora mismo la interfaz de TV y el control remoto real (`app/src/main/assets/remote.html`):

```bash
node preview/server.js
```

Luego abre:
- **TV Launcher:** `http://localhost:8080/tv`
- **Control Remoto:** `http://localhost:8080/`
