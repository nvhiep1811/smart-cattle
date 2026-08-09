#!/bin/sh
# ==================================================
# SmartCattle MinIO S3 Bucket Initialization Script
# ==================================================

# Wait for MinIO service to start
/usr/bin/mc alias set myminio http://minio:9000 minioadmin minioadmin;

# Create buckets if they don't exist
/usr/bin/mc mb myminio/cattle-images --ignore-existing;
/usr/bin/mc mb myminio/cattle-videos --ignore-existing;
/usr/bin/mc mb myminio/medical-docs --ignore-existing;

# Set public read policy for cattle-images bucket
/usr/bin/mc anonymous set download myminio/cattle-images;

echo "MinIO buckets initialization completed successfully.";
exit 0;
