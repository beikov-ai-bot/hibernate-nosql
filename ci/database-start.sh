#! /bin/bash

DIR="$( cd "$( dirname "${BASH_SOURCE[0]}" )" >/dev/null 2>&1 && pwd )"

if [ "$RDBMS" == 'neo4j' ]; then
  bash $DIR/../db.sh neo4j
elif [ "$RDBMS" == 'neo4j_5_26' ]; then
  bash $DIR/../db.sh neo4j_5_26
elif [ "$RDBMS" == 'chroma' ]; then
  bash $DIR/../db.sh chroma
elif [ "$RDBMS" == 'pinecone' ]; then
  bash $DIR/../db.sh pinecone
elif [ "$RDBMS" == 'qdrant' ]; then
  bash $DIR/../db.sh qdrant
elif [ "$RDBMS" == 'weaviate' ]; then
  bash $DIR/../db.sh weaviate
elif [ "$RDBMS" == 'milvus_2_6' ]; then
  bash $DIR/../db.sh milvus_2_6
elif [ "$RDBMS" == 'milvus_3_0' ]; then
  bash $DIR/../db.sh milvus_3_0
fi