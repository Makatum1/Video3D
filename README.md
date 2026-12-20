# Video3D

Aplicación Android nativa (Kotlin + Jetpack Compose) para limpiar archivos GPX, visualizar recorridos en 3D con Mapbox, ubicar fotos por EXIF/hora, sincronizar música y exportar vídeos MP4.

## Requisitos

- JDK 17+ y Android SDK (API 29+, `compileSdk`/`targetSdk` 37).
- Clave pública de Mapbox (`MAPBOX_ACCESS_TOKEN`) configurada en el panel **Secrets** de AI Studio o en el archivo `.env` local (usa `.env.example` como plantilla).

## Keystores para compilar en local

Los archivos `debug.keystore` y `my-upload-key.jks` **no** deben subirse al repositorio.

### 1. `debug.keystore` (compilación debug)

El proyecto firma la variante `debug` con `debug.keystore` en la raíz del proyecto (`storepass` y `keypass`: `android`, alias: `androiddebugkey`):

```bash
keytool -genkey -v \
  -keystore debug.keystore \
  -storepass android \
  -alias androiddebugkey \
  -keypass android \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000 \
  -dname "CN=Android Debug,O=Android,C=US"
```

### 2. `my-upload-key.jks` (compilación release)

La variante `release` lee la ruta y las contraseñas desde variables de entorno (alias obligatorio: `upload`):

```bash
keytool -genkey -v \
  -keystore my-upload-key.jks \
  -alias upload \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000
```

Exporta las credenciales en tu entorno (o en los secretos de CI) antes de compilar `release`:

```bash
export KEYSTORE_PATH="$(pwd)/my-upload-key.jks"
export STORE_PASSWORD="tu_password_del_keystore"
export KEY_PASSWORD="tu_password_de_la_clave"
```

## Compilación y tests

- Tests unitarios (JVM + Robolectric):
  ```bash
  ./gradlew :app:testDebugUnitTest
  ```
- Compilación debug:
  ```bash
  ./gradlew :app:assembleDebug
  ```
- Compilación release (con R8 / `isMinifyEnabled` y `isShrinkResources`):
  ```bash
  ./gradlew :app:assembleRelease
  ```
