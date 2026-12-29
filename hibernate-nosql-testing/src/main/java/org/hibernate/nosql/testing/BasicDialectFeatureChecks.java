package org.hibernate.nosql.testing;

import org.hibernate.chroma.ChromaDialect;
import org.hibernate.dialect.Dialect;
import org.hibernate.milvus.MilvusDialect;
import org.hibernate.pinecone.PineconeDialect;
import org.hibernate.qdrant.QdrantDialect;
import org.hibernate.weaviate.WeaviateDialect;
import org.hibernate.sql.spi.StringBuilderSqlAppender;
import org.hibernate.testing.orm.junit.DialectFeatureCheck;

import java.util.UUID;

public final class BasicDialectFeatureChecks {
	private BasicDialectFeatureChecks() {
	}

	public static class SupportsEmptyLongText implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Chroma stores long text as document, and can't tell an empty document from no document
			return !(dialect instanceof ChromaDialect);
		}
	}

	public static class SupportsArbitraryNumerics implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Milvus only supports float/double
			// Chroma only supports 64-bit integer and floating point numbers
			// Qdrant only supports 64-bit integer and floating point numbers
			// Weaviate only supports integers up to 2^53 and 64-bit floating point numbers
			// Pinecone stores every number as 64-bit floating point number
			return !(dialect instanceof MilvusDialect) && !(dialect instanceof ChromaDialect) && !(dialect instanceof QdrantDialect)
					&& !(dialect instanceof WeaviateDialect)
					&& !(dialect instanceof PineconeDialect);
		}
	}

	public static class SupportsCompositePrimaryKey implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Milvus and Chroma only support a single primary key
			// Qdrant only supports a single integer or UUID as id of a point
			// Weaviate only supports a single integer or UUID as id of an object
			// Pinecone only supports a single string as id of a record
			return !(dialect instanceof MilvusDialect) && !(dialect instanceof ChromaDialect) && !(dialect instanceof QdrantDialect)
					&& !(dialect instanceof WeaviateDialect)
					&& !(dialect instanceof PineconeDialect);
		}
	}

	public static class SupportsJoins implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Milvus and Chroma do not support joins
			// Qdrant does not support joins
			// Weaviate does not support joins
			// Pinecone does not support joins
			return !(dialect instanceof MilvusDialect) && !(dialect instanceof ChromaDialect) && !(dialect instanceof QdrantDialect)
					&& !(dialect instanceof WeaviateDialect)
					&& !(dialect instanceof PineconeDialect);
		}
	}

	public static class SupportsPartialUpdate implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Milvus can only replace the whole data, never update the data partially
			return !(dialect instanceof MilvusDialect);
		}
	}

	public static class SupportsJoinTableCollections implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Milvus does not support joins, but MilvusMetadataContributor takes care of making fetches of collection
			// parts through separate selects. This expects that the MilvusSettings#JOIN_TABLE_COMPATIBILITY is true.
			// Chroma does not support join tables or collection tables at all
			// Qdrant does not support join tables or collection tables at all
			// Weaviate does not support join tables or collection tables at all
			// Pinecone does not support join tables or collection tables at all
			return !(dialect instanceof ChromaDialect) && !(dialect instanceof QdrantDialect) && !(dialect instanceof WeaviateDialect)
					&& !(dialect instanceof PineconeDialect);
		}
	}

	public static class SupportsCollectionTables implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Chroma does not support collection tables, since it can only filter by the id of a record
			// and has no means to model the composite key of a collection table
			// Qdrant has no means to model the composite key of a collection table
			// Weaviate has no means to model the composite key of a collection table
			// Pinecone has no means to model the composite key of a collection table
			return !(dialect instanceof ChromaDialect) && !(dialect instanceof QdrantDialect) && !(dialect instanceof WeaviateDialect)
					&& !(dialect instanceof PineconeDialect);
		}
	}

	public static class SupportsTableSequences implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// TableGenerator requires SQL support to function, so no NoSQL database can support this ATM
			return false;
		}
	}

	public static class SupportsUnion implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// UnionSubclassEntityPersister requires SQL support to function, so no NoSQL database can support this ATM
			return false;
		}
	}

	public static class SupportsOptimisticLocking implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Milvus does not allow a predicate in the UPSERT statement
			// Chroma does not report whether an update affected a record
			// Qdrant does not report whether an update with a filter affected a point
			// Weaviate can only update an object by id, so a version check would not be atomic
			// Pinecone can only replace a record by id, so a version check would not be atomic
			return !(dialect instanceof MilvusDialect) && !(dialect instanceof ChromaDialect) && !(dialect instanceof QdrantDialect)
					&& !(dialect instanceof WeaviateDialect)
					&& !(dialect instanceof PineconeDialect);
		}
	}

	public static class SupportsSelectingNonColumns implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Milvus does not allow selection of anything but columns
			// Chroma only allows selecting columns and the distance of a vector search
			// Qdrant only allows selecting columns and the distance of a vector search
			// Weaviate only allows selecting columns and the distance of a vector search
			// Pinecone only allows selecting columns and the distance of a vector search
			return !(dialect instanceof MilvusDialect) && !(dialect instanceof ChromaDialect) && !(dialect instanceof QdrantDialect)
					&& !(dialect instanceof WeaviateDialect)
					&& !(dialect instanceof PineconeDialect);
		}
	}

	public static class SupportsMutationQueries implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Milvus only supports updates by primary key
			return !(dialect instanceof MilvusDialect);
		}
	}

	public static class SupportsStaleRemoveDetection implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Milvus does not report whether a delete affected a record
			return !(dialect instanceof MilvusDialect);
		}
	}

	public static class SupportsCaseInsensitiveLike implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Milvus has no case-insensitive pattern matching and can't apply functions to a column
			// Qdrant has no case-insensitive pattern matching
			// Weaviate has no case-insensitive pattern matching
			// Pinecone has no pattern matching
			return !(dialect instanceof MilvusDialect) && !(dialect instanceof QdrantDialect) && !(dialect instanceof WeaviateDialect)
					&& !(dialect instanceof PineconeDialect);
		}
	}

	public static class SupportsLike implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Pinecone has no pattern matching
			return !(dialect instanceof ChromaDialect) && !(dialect instanceof PineconeDialect);
		}
	}

	public static class SupportsIdFilters implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Chroma and Pinecone can only select records by a list of ids, but can't filter by id otherwise
			return !(dialect instanceof ChromaDialect) && !(dialect instanceof PineconeDialect);
		}
	}

	public static class SupportsStringPrimaryKey implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// The id of a Qdrant point is either an unsigned 64-bit integer or a UUID
			// The id of a Weaviate object is a UUID, which can also represent an integer
			return !(dialect instanceof QdrantDialect) && !(dialect instanceof WeaviateDialect);
		}
	}

	public static class SupportsArbitraryLikePatterns implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// Qdrant only supports matching a whole string, a prefix or a substring
			// Pinecone has no pattern matching
			return !(dialect instanceof QdrantDialect)
					&& !(dialect instanceof PineconeDialect);
		}
	}

	public static class SupportsLikeOnSpecialCharacters implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// The wildcards of Weaviate don't match a line break, and it can't match the characters * and ? literally
			return !(dialect instanceof WeaviateDialect);
		}
	}

	public static class SupportsUUIDConstant implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			try {
				dialect.appendUUIDLiteral( new StringBuilderSqlAppender(), UUID.randomUUID() );
				return true;
			}
			catch (RuntimeException e) {
				return false;
			}
		}
	}

	public static class SupportsBinaryConstant implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			try {
				dialect.appendBinaryLiteral( new StringBuilderSqlAppender(), new byte[0] );
				return true;
			}
			catch (RuntimeException e) {
				return false;
			}
		}
	}
}
