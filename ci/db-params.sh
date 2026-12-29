#! /bin/bash

goal=
if [ "$RDBMS" == "h2" ] || [ "$RDBMS" == "" ]; then
  goal="releasePrepare"
  export GRADLE_OPTS=-Dorg.gradle.jvmargs='-Dlog4j2.disableJmx -Xmx4g -XX:MaxMetaspaceSize=768m -XX:+HeapDumpOnOutOfMemoryError -Duser.language=en -Duser.country=US -Duser.timezone=UTC -Dfile.encoding=UTF-8'
elif [ "$RDBMS" == "neo4j" ] || [ "$RDBMS" == "neo4j_5_26" ]; then
  goal="-Pdb=neo4j"
elif [ "$RDBMS" == "chroma" ]; then
  goal="-Pdb=chroma"
elif [ "$RDBMS" == "pinecone" ]; then
  goal="-Pdb=pinecone"
elif [ "$RDBMS" == "qdrant" ]; then
  goal="-Pdb=qdrant"
elif [ "$RDBMS" == "weaviate" ]; then
  goal="-Pdb=weaviate"
elif [ "$RDBMS" == "milvus_2_6" ]; then
  goal="-Pdb=milvus -PdbVersion=2.6"
elif [ "$RDBMS" == "milvus_3_0" ]; then
  goal="-Pdb=milvus -PdbVersion=3.0"
else
  echo "Invalid value for RDBMS: $RDBMS"
  exit 1
fi

function logAndExec() {
  echo 1>&2 "Executing:" "${@}"
  exec "${@}"
}
