#!/bin/bash
set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
K8S_DIR="$SCRIPT_DIR/../deploy/k8s"
NAMESPACE="conductor-file-storage"

# --- Build server image ---
echo "Building Conductor server image..."
cd "$SCRIPT_DIR/.."
docker build -t conductor:server -f docker/server/Dockerfile .

# --- Deploy to K8s ---
echo "Deploying to Kubernetes (namespace: $NAMESPACE)..."
kubectl apply -k "$K8S_DIR"

echo "Waiting for Postgres..."
kubectl -n "$NAMESPACE" wait --for=condition=ready pod -l app=postgres --timeout=60s

echo "Waiting for MinIO..."
kubectl -n "$NAMESPACE" wait --for=condition=ready pod -l app=minio --timeout=60s

echo "Waiting for bucket init job..."
kubectl -n "$NAMESPACE" wait --for=condition=complete job/minio-bucket-init --timeout=60s

echo "Waiting for Conductor server..."
kubectl -n "$NAMESPACE" wait --for=condition=ready pod -l app=conductor-server --timeout=120s

# --- Port-forward ---
echo "Port-forwarding Conductor server to localhost:8000..."
kubectl -n "$NAMESPACE" port-forward svc/conductor-server 8000:8080 &
PF_PID=$!
sleep 3

export SERVER_ROOT_URI="http://localhost:8000"

echo "Waiting for Conductor health at $SERVER_ROOT_URI/health..."
for i in $(seq 1 30); do
    if curl -sf "$SERVER_ROOT_URI/health" > /dev/null 2>&1; then
        echo "Conductor is up!"
        break
    fi
    if [ "$i" -eq 30 ]; then
        echo "ERROR: Conductor did not become healthy"
        kill $PF_PID 2>/dev/null
        kubectl -n "$NAMESPACE" logs -l app=conductor-server --tail=50
        kubectl delete namespace "$NAMESPACE" --ignore-not-found
        exit 1
    fi
    sleep 2
done

# --- Run tests ---
echo "Running file storage E2E tests..."
cd "$SCRIPT_DIR/.."
RUN_E2E=true ./gradlew :conductor-e2e:test \
    --tests "io.conductor.e2e.filestorage.*" \
    -DSERVER_ROOT_URI="$SERVER_ROOT_URI" \
    --no-daemon || TEST_EXIT=$?

# --- Teardown ---
echo "Stopping port-forward..."
kill $PF_PID 2>/dev/null

echo "Deleting namespace $NAMESPACE..."
kubectl delete namespace "$NAMESPACE" --ignore-not-found

exit ${TEST_EXIT:-0}
