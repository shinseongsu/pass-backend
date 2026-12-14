#!/bin/sh
# SeaweedFS for the lakehouse (08 6장 버킷, 13단계): one process with master, volume, filer and the S3 gateway.
# The S3 identities are written from the local env values at start, so no key is stored in the image or repo config.
# lake_writer (Polaris, Connect ②, maintenance) may read and write the `lakehouse` bucket; lake_reader (Trino) may only
# read it; lake_dbt (Trino's dbt catalog, 14단계) reads everything and writes only under silver/ and gold/.
set -eu
cat > /tmp/s3.json <<JSON
{"identities": [
  {"name": "lake_writer", "credentials": [{"accessKey": "$PASS_S3_ACCESS_KEY", "secretKey": "$PASS_S3_SECRET_KEY"}],
   "actions": ["Admin:lakehouse", "Read:lakehouse", "Write:lakehouse", "List:lakehouse", "Tagging:lakehouse"]},
  {"name": "lake_reader", "credentials": [{"accessKey": "$PASS_S3_READER_ACCESS_KEY", "secretKey": "$PASS_S3_READER_SECRET_KEY"}],
   "actions": ["Read:lakehouse", "List:lakehouse"]},
  {"name": "lake_dbt", "credentials": [{"accessKey": "$PASS_S3_DBT_ACCESS_KEY", "secretKey": "$PASS_S3_DBT_SECRET_KEY"}],
   "actions": ["Read:lakehouse", "List:lakehouse", "Write:lakehouse/silver/*", "Write:lakehouse/gold/*"]}
]}
JSON
exec weed server -dir=/data -ip=seaweedfs -ip.bind=0.0.0.0 -master.volumeSizeLimitMB=1024 -volume.max=0 \
  -s3 -s3.port=8333 -s3.config=/tmp/s3.json -s3.iam=false
