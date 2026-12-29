package org.hibernate.nosql.testing;

import org.hibernate.chroma.ChromaDialect;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.Environment;
import org.hibernate.dialect.Dialect;
import org.hibernate.milvus.MilvusDialect;
import org.hibernate.pinecone.PineconeDialect;
import org.hibernate.qdrant.QdrantDialect;
import org.hibernate.weaviate.WeaviateDialect;
import org.hibernate.testing.orm.junit.DialectFeatureCheck;

public final class VectorDialectFeatureChecks {
	private VectorDialectFeatureChecks() {
	}

	public static class SupportsExpressionsInSelectClause implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Milvus only supports selecting column references and aggregate functions
			// Chroma, Pinecone, Qdrant and Weaviate only support selecting column references and the distance of a vector search
			return !(dialect instanceof MilvusDialect) && !(dialect instanceof ChromaDialect)
					&& !(dialect instanceof QdrantDialect) && !(dialect instanceof WeaviateDialect)
					&& !(dialect instanceof PineconeDialect);
		}
	}

	public static class SupportsSparseVectorStorage implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// The Pinecone driver only supports sparse vectors with the Documents API,
			// which Pinecone Local, the emulator that needs the Vectors API, does not implement
			return !(dialect instanceof PineconeDialect)
					|| !String.valueOf( Environment.getProperties().get( AvailableSettings.URL ) ).contains( "api=vectors" );
		}
	}

	public static class SupportsBinaryOperationsOnNonBinaryVector implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Most databases only support the binary operations hamming and jaccard distance on binary vectors
			return !(dialect instanceof MilvusDialect) && !(dialect instanceof ChromaDialect)
					&& !(dialect instanceof QdrantDialect) && !(dialect instanceof WeaviateDialect)
					&& !(dialect instanceof PineconeDialect);
		}
	}

}
