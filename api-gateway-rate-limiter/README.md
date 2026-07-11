# 🚀 Spring Cloud API Gateway with Redis Rate Limiting

A high-performance, reactive API Gateway built with **Spring Boot 3**, **Spring Cloud Gateway**, and **Redis**. This project implements a robust **Token Bucket algorithm** using an atomic Redis Lua script to enforce distributed, race-condition-free rate limiting per client IP.

---

## 🏗️ Architecture

- **Spring Cloud Gateway (WebFlux)**: Handles non-blocking, asynchronous request routing.
- **Redis (Lettuce Client)**: Provides a centralized, blazing-fast data store for tracking API usage across multiple gateway instances.
- **Token Bucket Algorithm**: 
  - Allows bursts of traffic up to a maximum capacity.
  - Refills tokens at a steady, configured rate.
  - Executed atomically on Redis via Lua scripting to prevent race conditions during concurrent requests.

---

## 🛠️ Tech Stack

- **Java 24**
- **Spring Boot 3.4.1**
- **Spring Cloud Gateway 2024.0.0**
- **Spring Data Redis Reactive**
- **Docker & Docker Compose**

---

## ⚙️ Configuration (`application.yml`)

Rate limits are configured per route path using a fallback default.

```yaml
rate-limiter:
  default:
    bucket-capacity: 20        # max tokens in the bucket
    refill-rate: 10            # tokens added per second
    initial-tokens: 20         # tokens available on first request
  endpoints:
    "/api/public/**":
      bucket-capacity: 50
      refill-rate: 25
      initial-tokens: 50
    "/api/private/**":
      bucket-capacity: 10
      refill-rate: 5
      initial-tokens: 10
```

---

## 🚀 Getting Started

### Prerequisites
- **Java 17+** (Configured for Java 24)
- **Redis** running locally (Port 6379) or Docker

### Option 1: Run with Docker Compose (Easiest)
This will spin up both the Redis database and the Spring Boot application containers.

```bash
docker-compose up --build
```

### Option 2: Run Natively (Windows/Linux/macOS)
*Ensure you have a local instance of Redis running on `localhost:6379`.*

Use the included Maven wrapper to build and run the application without installing Maven:

**Windows:**
```powershell
.\mvnw.cmd spring-boot:run
```

**Linux / macOS:**
```bash
./mvnw spring-boot:run
```

---

## 🧪 Testing the Rate Limiter

The application includes an internal test controller with dummy endpoints to test the routing and rate limiting.

### 1. Standard Request (200 OK)
```bash
curl -i http://localhost:8080/api/public/health
```

**Response Headers:**
Notice the custom `X-RateLimit` headers injected by our gateway filter.
```http
HTTP/1.1 200 OK
X-RateLimit-Limit: 50
X-RateLimit-Remaining: 49
X-RateLimit-Reset: 1720692123
Content-Type: application/json
```

### 2. Exceeding the Limit (429 Too Many Requests)
If you fire requests faster than the refill rate, the bucket will empty, and the Gateway will intercept and reject the request.

```bash
# Fire 60 rapid requests in PowerShell to trigger the block
for ($i = 1; $i -le 60; $i++) {
    Invoke-WebRequest http://localhost:8080/api/public/health -UseBasicParsing -SkipHttpErrorCheck
}
```

**Response:**
```json
{
  "status": 429,
  "error": "Too Many Requests",
  "message": "Rate limit exceeded. Please try again later.",
  "retryAfterSeconds": 0.04
}
```

---

## 📂 Project Structure

```text
api-gateway-rate-limiter/
├── src/main/java/com/example/gateway/
│   ├── config/
│   │   ├── RedisConfig.java        # Reactive Redis templates setup
│   │   └── GatewayConfig.java      # Programmatic route definitions
│   ├── filter/
│   │   └── RateLimiterFilter.java  # Custom GatewayFilter (IP extraction & 429 responses)
│   ├── service/
│   │   └── TokenBucketService.java # Atomic Lua-script Token Bucket logic
│   └── controller/
│       └── TestController.java     # Internal dummy endpoints for testing
├── src/main/resources/
│   └── application.yml             # App configuration
├── Dockerfile                      # Multi-stage Docker build
└── docker-compose.yml              # Orchestration for Redis & Gateway
```

---

## 🔍 How it Works (The Lua Script)

Instead of making multiple round-trips to Redis (GET count -> calculate -> SET count), which causes severe race conditions under load, this project uses an atomic Lua script. 

The script is sent to Redis and executed as a single, uninterruptible operation:
1. Reads the current tokens and last refill timestamp.
2. Calculates how many tokens should be added based on time elapsed (`elapsed * refill_rate`).
3. Determines if the request is allowed (tokens >= 1).
4. Decrements the token count if allowed.
5. Saves the updated state back to Redis and sets an expiration TTL to automatically clean up inactive client keys.
