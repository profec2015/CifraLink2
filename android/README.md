# CifraLink para Android (proyecto nativo APK)

Esta carpeta contiene el código fuente nativo en **Kotlin + Gradle** para compilar el archivo `.apk` instalable de **CifraLink**.

## Qué incluye la app nativa
- **Selector nativo de cualquier tipo de archivo** (fotos, vídeos, PDF, documentos, audio, ZIP, APK) con selección múltiple.
- **Recepción desde el menú Compartir de Android** (`ACTION_SEND` y `ACTION_SEND_MULTIPLE`) para enviar archivos directamente desde Galería o Archivos.
- **Descarga directa en `Descargas/CifraLink`** mediante `MediaStore` al guardar archivos descifrados.
- **Hoja nativa de compartir de Android** para enviar enlaces cifrados por WhatsApp, Telegram o correo.
- **Apertura directa de enlaces cifrados** (`https://ais-pre-r7cmrxuefzsjrsiurr5eeu-17278758699.europe-west2.run.app/?sala=...`).
- **Seguridad reforzada**: solo permite HTTPS/WSS, bloquea tráfico en texto plano, desactiva copias en la nube (`allowBackup=false`) y sanea los nombres de archivo antes de guardarlos.

## Opción 1: Generar el `.apk` sin instalar nada (GitHub Actions)
1. Sube este proyecto a un repositorio de GitHub.
2. Ve a la pestaña **Actions** en GitHub y selecciona **Build Android APK** → **Run workflow**.
3. Al finalizar (aprox. 2–3 minutos), descarga el archivo **`CifraLink-debug-apk`** e instálalo en tu móvil Android.

## Opción 2: Compilar localmente con Android Studio
1. Abre **Android Studio** y selecciona **Open** sobre la carpeta `android/`.
2. Espera a que Gradle sincronice las dependencias (requiere JDK 17 y Android SDK 35).
3. Ve a **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
4. El instalador quedará en `android/app/build/outputs/apk/debug/app-debug.apk`.

## Cambiar la URL del servidor (si publicas tu propia dirección)
Edita el valor `app_base_url` en `android/app/src/main/res/values/strings.xml` y el `android:host` en `android/app/src/main/AndroidManifest.xml`.
