# Integración continua

GitHub Actions valida la base técnica en cada `push`, en cada Pull Request hacia `develop` o `main`
y mediante ejecución manual (`workflow_dispatch`). El workflow no usa filtros de rutas: todos los
componentes se validan juntos para no omitir regresiones en configuración o contratos compartidos.

La ejecución nueva del mismo Pull Request o rama cancela la anterior mediante `concurrency`.
El workflow usa `contents: read`; los jobs que publican imágenes solicitan además `packages: write`.
No despliega entornos. En eventos `push` publica en GHCR las imágenes integrada y de preprocessing
identificadas por SHA; en Pull Requests las construye y prueba sin publicarlas.

## Checks

- **Backend CI** (`ubuntu-latest`, máximo 20 minutos): configura Temurin JDK 21, restaura el caché
  Maven, ejecuta `./mvnw -B -Pci-ordinary clean test` y empaqueta desde `backend/`.
  Conserva los XML de Surefire. Las cinco pruebas de migración autónomas usan PostgreSQL
  efímero con Testcontainers y Flyway. El perfil conserva el negativo de RuntimeGate y las pruebas
  autosuficientes. La suite E con custodia se ejecuta por separado.
- **Preprocessing CI** (`ubuntu-latest`, máximo 15 minutos): configura Python 3.12, restaura el
  caché de pip basado en `preprocessing-service/pyproject.toml`, instala
  `python -m pip install -e ".[dev]"`, ejecuta `python -m pytest` y
  `python -m ruff check .`, construye la imagen Docker y verifica `GET /health` del contenedor.
  El contenedor temporal se elimina incluso si la comprobación falla. Solo después de completar
  esas verificaciones, los eventos `push` publican
  `ghcr.io/elvisman2/identipat-preprocessing:sha-<commit>` y reportan su digest SHA-256; los Pull
  Requests construyen y prueban sin publicar.
- **Frontend CI** (`ubuntu-latest`, máximo 20 minutos): usa Node.js 24.11.0, ejecuta `npm ci`, los
  tests ChromeHeadless y el build estático de producción. Verifica que exista `browser/index.html`
  y que no se genere un servidor SSR de runtime.
- **Integrated image** (`ubuntu-latest`, máximo 30 minutos): después de los tres stacks, construye
  el Dockerfile raíz. El [smoke V18 y su política de delegación](../operations/F2-BD-01F-provisioning.md#smoke-v18-de-ci) usan D.4
  sobre un destino sintético efímero y validan TLS, RuntimeGate, raíz, bundle, ruta cliente, 404 de API,
  protección ADMIN y ausencia de Node/Maven/Python en runtime. En `push` publica
  `ghcr.io/<owner>/<repo>:sha-<commit>` y reporta su digest.

Un check verde confirma que esas validaciones terminaron correctamente. Uno rojo bloquea la
validación técnica de ese componente y debe revisarse antes de integrar cambios. CI valida; no
despliega a DEV, QA ni producción.

## Reproducción local

En Windows, para el backend:

```powershell
cd backend
.\mvnw.cmd -B -Pci-ordinary clean test
.\mvnw.cmd clean package -DskipTests
```

Para el servicio Python con Python 3.12 y Docker disponibles:

```bash
cd preprocessing-service
python -m pip install --upgrade pip
python -m pip install -e ".[dev]"
python -m pytest
python -m ruff check .
docker build -t identipat-preprocessing:local .
```

Para frontend e imagen integrada, desde la raíz:

```bash
cd frontend
npm ci
npm test -- --watch=false --browsers=ChromeHeadlessNoGpu
npm run build:prod
cd ..
docker build -t identipat-integrated:local .
```

Para el smoke local, sigue el [procedimiento de ejecución autorizada](../operations/F2-BD-01F-provisioning.md#smoke-v18-de-ci).

## Protección de ramas recomendada

Configurar manualmente GitHub Branch Protection para exigir Pull Request y los checks **Backend
CI**, **Frontend CI**, **Preprocessing CI** e **Integrated image** en `main`. En `develop`, exigirlos
o recomendarlos según la política del equipo. Esta configuración no se gestiona desde el workflow.
