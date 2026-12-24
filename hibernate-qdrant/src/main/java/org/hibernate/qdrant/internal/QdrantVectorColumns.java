/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.internal;

import org.hibernate.qdrant.QdrantSettings;
import org.hibernate.service.Service;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A service of a session factory that knows the distance metric of the vector columns.
 * <p>
 * The metric of a vector column is only known to the boot model, so the {@link QdrantIntegrator}
 * registers the vector columns, and the {@link QdrantSqlAstTranslator} looks them up, in order to
 * <ul>
 *     <li>check that a distance function matches the metric of the vector column that it is applied to</li>
 *     <li>take care of the payload entry that contains the original data of a vector column
 *     that uses the <code>cosine</code> metric, see {@link QdrantSettings#RETAIN_ORIGINAL_VECTORS}</li>
 * </ul>
 */
public class QdrantVectorColumns implements Service {

	private final boolean retainOriginalVectors;
	private final Map<String, Map<String, String>> metrics = new ConcurrentHashMap<>();
	private final Map<String, Set<String>> normalizedVectorColumns = new ConcurrentHashMap<>();

	public QdrantVectorColumns(boolean retainOriginalVectors) {
		this.retainOriginalVectors = retainOriginalVectors;
	}

	/**
	 * Whether the original data of a vector column that Qdrant normalizes is additionally stored
	 * as payload entry and read from there.
	 */
	public boolean isRetainOriginalVectors() {
		return retainOriginalVectors;
	}

	/**
	 * The distance metric of the vector column of the collection i.e. <code>cosine</code>, <code>l2</code>,
	 * <code>ip</code> or <code>l1</code>, or <code>null</code> if the column is not known.
	 */
	public String getMetric(String collection, String vectorColumn) {
		final Map<String, String> collectionMetrics = collection == null ? null : metrics.get( collection );
		return collectionMetrics == null ? null : collectionMetrics.get( vectorColumn );
	}

	/**
	 * The vector columns of the collection that Qdrant normalizes when storing them,
	 * which are the float vectors that use the <code>cosine</code> metric.
	 */
	public Set<String> getNormalizedVectorColumns(String collection) {
		final Set<String> columns = collection == null ? null : normalizedVectorColumns.get( collection );
		return columns == null ? Set.of() : columns;
	}

	/**
	 * Registers the distance metric by vector column of a collection,
	 * and the vector columns that Qdrant normalizes when storing them.
	 */
	public void register(String collection, Map<String, String> vectorMetrics, Set<String> normalizedVectorColumns) {
		metrics.put( collection, Map.copyOf( vectorMetrics ) );
		this.normalizedVectorColumns.put( collection, Set.copyOf( normalizedVectorColumns ) );
	}
}
