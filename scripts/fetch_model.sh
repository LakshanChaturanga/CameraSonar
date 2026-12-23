#!/usr/bin/env bash
# Downloads the on-device object-detection model (EfficientDet-Lite0, ~4.5 MB, Apache-2.0)
set -euo pipefail
DEST="$(dirname "$0")/../app/src/main/assets/efficientdet_lite0.tflite"
URL="https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/float16/1/efficientdet_lite0.tflite"
if [ -s "$DEST" ]; then echo "Model already present."; exit 0; fi
curl -fL --retry 3 -o "$DEST" "$URL"
echo "Model saved to $DEST"
