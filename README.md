# Smart Seaman Mobile API

Spring Boot 4.2.1 REST API backend for the Smart Seaman mobile application.

---

## Prerequisites

- JDK 25 with `JAVA_HOME` pointing to that JDK
- Use the included Maven wrapper `./mvnw` (Maven 3.9.9)
- `JWT_SECRET` must be Base64-encoded and decode to at least 32 bytes for HS256. Keep the existing key if it meets this requirement. Rotating it invalidates existing tokens.
- MySQL 8.0+ (for local DB option)
- Docker (for container deployment)

---

## Run with System Maven (mvn)

หาก Maven Wrapper (`./mvnw`) ไม่พร้อมใช้งาน ให้ใช้ `mvn` ที่ติดตั้งไว้ในระบบแทน โดย set environment variables ก่อนรัน:

```bash
export DB_URL="jdbc:mysql://<host>:<port>/<database>?autoReconnect=true&useSSL=false"
export DB_USERNAME="<db_user>"
export DB_PASSWORD="<db_password>"
export DO_SPACES_KEY="<digitalocean_spaces_key>"
export DO_SPACES_SECRET="<digitalocean_spaces_secret>"
export ENCRYPT_KEY="<encrypt_key>"
export JWT_SECRET="<jwt_secret>"
export MAIL_PASSWORD="<gmail_app_password>"
export FCM_CREDENTIAL_FILE="<absolute_path_to_firebase_json>"

mvn spring-boot:run
```

หรือรวมเป็นบรรทัดเดียว:

```bash
DB_URL="..." DB_USERNAME="..." DB_PASSWORD="..." \
DO_SPACES_KEY="..." DO_SPACES_SECRET="..." \
ENCRYPT_KEY="..." JWT_SECRET="..." \
MAIL_PASSWORD="..." FCM_CREDENTIAL_FILE="..." \
mvn spring-boot:run
```

> **Note:** ค่า config จริงอยู่ที่ `config/mobile/prod/.env` (ไม่ได้ commit เข้า repo)

API พร้อมใช้งานที่: `http://localhost:8080`
Swagger UI: `http://localhost:8080/smart-seaman-swagger`

---

## Run Locally (Development)

### Docker with automatic reload

Run `./run-local.sh` with Docker running. It uses Java 25 (matching `pom.xml`),
mounts `src/` and `pom.xml`, and exposes the API at `http://localhost:30000`.
The default config directory is `../config/mobile-api/non-prod`, containing
`.env` and `smart-seaman-firebase.json`. Override it when needed:

```bash
CONFIG_DIR=/Users/sk/works/products/smartseaman.com/source-code/config/mobile-api/non-prod ./run-local.sh
docker logs -f smart-seaman-mobile-api
```

The script replaces the existing `smart-seaman-mobile-api` container. Maven
dependencies remain cached in a named Docker volume. Initial startup may take
longer while dependencies download. Java/resource changes are checked every two
seconds, compiled, and trigger a DevTools restart after successful compilation.
Compile errors appear in the container logs; fix and save again to retry.
After changing dependencies in `pom.xml`, environment variables, or the development
scripts, rerun `./run-local.sh`. Stop development with
`docker stop smart-seaman-mobile-api`. The production `Dockerfile` is unchanged.

### Option A — ใช้ Dev DB บน DigitalOcean (แนะนำ ไม่ต้องติดตั้ง MySQL)

1. แก้ไขไฟล์ `src/main/resources/application-local.properties`
   Uncomment ส่วน Dev DB และ comment ส่วน Local MySQL:

   ```properties
   #smart.seaman.datasource.url=jdbc:mysql://localhost:3306/smartseaman...
   #smart.seaman.datasource.username=root
   #smart.seaman.datasource.password=P@ssw0rd

   smart.seaman.datasource.url=jdbc:mysql://dev-smartseaman-db-01-do-user-7722588-0.b.db.ondigitalocean.com:25060/dev-seaman?autoReconnect=true&useSSL=false
   smart.seaman.datasource.username=dev-seaman-user
   smart.seaman.datasource.password=
   ```

2. รัน application:

   ```bash
   ./mvnw spring-boot:run -Dspring-boot.run.profiles=local
   ```

3. API พร้อมใช้งานที่: `http://localhost:8081`
   Swagger UI: `http://localhost:8081/smart-seaman-swagger`

---

### Option B — ใช้ Local MySQL

1. สร้าง database ใน MySQL:

   ```sql
   CREATE DATABASE smartseaman CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
   ```

2. Import SQL views จาก `src/main/resources/SQL/CreateView.sql`

3. แก้ไขไฟล์ `src/main/resources/application-local.properties`
   ตั้งค่า username/password ให้ตรงกับ local MySQL ของคุณ:

   ```properties
   smart.seaman.datasource.url=jdbc:mysql://localhost:3306/smartseaman?autoreconnect=true
   smart.seaman.datasource.username=root
   smart.seaman.datasource.password=P@ssw0rd
   ```

4. รัน application:

   ```bash
   ./mvnw spring-boot:run -Dspring-boot.run.profiles=local
   ```

5. API พร้อมใช้งานที่: `http://localhost:8081`

---

## Build & Run with Docker

Both `deploy-non-prod.sh` and `deploy-prod.sh` build the JAR and Docker image
before stopping the current container. To check packaging without deploying,
run the following from the repository root.

```bash
bash scripts/package-java25.sh clean package
```

The script uses the Maven wrapper with JDK 25 from `JAVA_HOME`, common install
locations or the current path. If no JDK 25 is available, it runs the wrapper
in `eclipse-temurin:25-jdk` using the deployment user's UID, GID and Maven
cache (`$HOME/.m2`). The first build requires access to Docker Hub and Maven
Central. Set `JAVA_HOME` to a JDK 25 directory for a custom `MVN_CMD`, or
unset `MVN_CMD` to allow the Docker fallback.

### 1. Build JAR

```bash
./mvnw clean package -DskipTests
```

### 2. Build Docker Image

```bash
docker build -t smart-seaman-mobile-api:latest .
```

### 3. Run Container

```bash

mvn clean package -DskipTests && docker build -t smart-seaman-mobile-api:latest .


```

### Run Docker with configuration

#### Docker build on local

```bash

docker run --name smart-seaman-mobile-api -d \
  --env-file /Users/sk/works/products/smartseaman.com/source-code/config/mobile-api/non-prod/.env \
  -v /Users/sk/works/products/smartseaman.com/source-code/config/mobile-api/non-prod/smart-seaman-firebase.json:/app/firebase.json \
  -e FCM_CREDENTIAL_FILE=/app/firebase.json \
  -it -p 30000:8080/tcp \
  smart-seaman-mobile-api
  

```

#### Docker build on nonprod
```bash

docker run --name smart-seaman-mobile-api -d \
  --env-file /home/ssmuser/apps/config/mobile-api/non-prod/.env \
  -v /home/ssmuser/apps/config/mobile-api/non-prod/smart-seaman-firebase.json:/app/firebase.json \
  -v /home/ssmuser/apps/logs-srv/mobile-api/logs:../logs \
  -e FCM_CREDENTIAL_FILE=/app/firebase.json \
  -it -p 30000:8080/tcp \
  smart-seaman-mobile-api:latest

```


#### Docker build on prod
```bash

docker run --name smart-seaman-mobile-api-0.6 -d \
  --env-file /home/ssmuser/apps/config/mobile/prod/.env \
  -v /home/ssmuser/apps/config/mobile/prod/smart-seaman-firebase.json:/app/firebase.json \
  -v /home/ssmuser/apps-logs-service/smart-seaman-mobile-api/logs:/apps-logs-service/smart-seaman-mobile-api/logs \
  -e FCM_CREDENTIAL_FILE=/app/firebase.json \
  -it -p 30000:8080/tcp \
  xoftspace/smart-seaman-mobile-api:0.6

```

> **Note:** Container ใช้ config จาก `application.properties` (prod profile) โดย default
> Port mapping: host `30000` → container `8080`

### ดู Logs

```bash
docker logs -f smart-seaman-mobile-api
```

### หยุด / ลบ Container

```bash
docker stop smart-seaman-mobile-api
docker rm smart-seaman-mobile-api
```

---

## Environment Profiles

| Profile | คำสั่ง | Database |
| ------- | ------ | -------- |
| `local` | `-Dspring-boot.run.profiles=local` | Local MySQL หรือ Dev DB |
| `prod` (default) | (ไม่ต้องระบุ) | Production DB บน DigitalOcean |

---

## Run Tests

```bash
# รัน tests ทั้งหมด
./mvnw test

# รัน test class เฉพาะ
./mvnw test -Dtest=ClassName
```


## Update JAVA VERSION

### ติดตั้ง Java
```bash

sudo apt update
sudo apt install -y openjdk-25-jdk

```

ตรวจสอบ Java ที่ติดตั้ง:
```bash
ls -la /usr/lib/jvm/
```

จากนั้นเลือก Java 25 เป็นค่าเริ่มต้น:
```bash
sudo update-alternatives --config java
sudo update-alternatives --config javac
```

ตรวจสอบ Java ที่ติดตั้ง:
```bash
ls -la /usr/lib/jvm/
```

เพิ่มลงใน ~/.bashrc:
```bash
echo 'export JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64' >> ~/.bashrc
echo 'export PATH=$JAVA_HOME/bin:$PATH' >> ~/.bashrc
source ~/.bashrc
```


# Add Scan code 

```bash

./mvnw clean verify sonar:sonar \
  -Dsonar.host.url=http://localhost:9000 \
  -Dsonar.token=sqp_b40e93ebe0c4f5b42bbc30a6d496b05f23ac47e7

```

```bash

mvn clean verify org.sonarsource.scanner.maven:sonar-maven-plugin:sonar \
  -Dsonar.projectKey=smart-seaman-mobile-api \
  -Dsonar.projectName='smart-seaman-mobile-api' \
  -Dsonar.host.url=http://localhost:9000 \
  -Dsonar.token=sqp_b40e93ebe0c4f5b42bbc30a6d496b05f23ac47e7

```
