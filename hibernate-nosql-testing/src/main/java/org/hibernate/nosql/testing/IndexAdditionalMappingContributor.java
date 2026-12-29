package org.hibernate.nosql.testing;

import org.hibernate.boot.ResourceStreamLocator;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.spi.AdditionalMappingContributions;
import org.hibernate.boot.spi.AdditionalMappingContributor;
import org.hibernate.boot.spi.InFlightMetadataCollector;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.chroma.ChromaDialect;
import org.hibernate.dialect.Dialect;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Index;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Table;
import org.hibernate.milvus.MilvusDialect;
import org.hibernate.pinecone.PineconeDialect;
import org.hibernate.qdrant.QdrantDialect;
import org.hibernate.weaviate.WeaviateDialect;

import java.util.List;
import java.util.Locale;

/**
 * Vector stores usually require choosing the distance metric of a vector column upfront through an index.
 * The vector tests use one entity per metric, named {@code <Metric>VectorEntity} e.g. {@code CosineVectorEntity},
 * that has a single vector column named {@value #VECTOR_COLUMN_NAME}.
 * This contributor adds a matching index for such entities if the store supports the metric.
 */
public class IndexAdditionalMappingContributor implements AdditionalMappingContributor {

	public static final String VECTOR_COLUMN_NAME = "embedding";
	private static final String ENTITY_NAME_SUFFIX = "VectorEntity";

	@Override
	public void contribute(
			AdditionalMappingContributions contributions,
			InFlightMetadataCollector metadata,
			ResourceStreamLocator resourceStreamLocator,
			MetadataBuildingContext buildingContext) {
		final List<String> supportedMetrics = supportedMetrics( metadata.getDatabase().getDialect() );
		if ( supportedMetrics.isEmpty() ) {
			return;
		}
		for ( PersistentClass entityBinding : metadata.getEntityBindings() ) {
			final String jpaEntityName = entityBinding.getJpaEntityName();
			if ( jpaEntityName == null || !jpaEntityName.endsWith( ENTITY_NAME_SUFFIX ) ) {
				continue;
			}
			final String metric = jpaEntityName
					.substring( 0, jpaEntityName.length() - ENTITY_NAME_SUFFIX.length() )
					.toLowerCase( Locale.ROOT );
			if ( !supportedMetrics.contains( metric ) ) {
				continue;
			}
			final Table table = entityBinding.getTable();
			final Column column = table.getColumn( Identifier.toIdentifier( VECTOR_COLUMN_NAME ) );
			if ( column != null ) {
				final Index index = table.getOrCreateIndex( "vec_" + metric );
				index.addColumn( column );
				index.setOptions( "metric=" + metric );
			}
		}
	}

	private static List<String> supportedMetrics(Dialect dialect) {
		if ( dialect instanceof MilvusDialect ) {
			return List.of( "ip", "cosine", "l2", "hamming", "jaccard" );
		}
		else if ( dialect instanceof ChromaDialect ) {
			return List.of( "ip", "cosine", "l2" );
		}
		else if ( dialect instanceof PineconeDialect ) {
			return List.of( "ip", "cosine", "l2" );
		}
		else if ( dialect instanceof QdrantDialect ) {
			return List.of( "ip", "cosine", "l2", "l1" );
		}
		else if ( dialect instanceof WeaviateDialect ) {
			return List.of( "ip", "cosine", "l2", "l1", "hamming" );
		}
		return List.of();
	}
}
