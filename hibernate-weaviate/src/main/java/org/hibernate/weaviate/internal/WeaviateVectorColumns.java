/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.internal;

import org.hibernate.service.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A service of a session factory that knows the distance metric of the vector columns.
 * <p>
 * The metric of a vector column is only known to the boot model, so the {@link WeaviateIntegrator}
 * registers the vector columns, and the {@link WeaviateSqlAstTranslator} looks them up, in order to
 * check that a distance function matches the metric of the vector column that it is applied to.
 */
public class WeaviateVectorColumns implements Service {

	private final Map<String, Map<String, String>> metrics = new ConcurrentHashMap<>();

	/**
	 * The distance metric of the vector column of the collection i.e. <code>cosine</code>, <code>l2</code>,
	 * <code>ip</code>, <code>l1</code> or <code>hamming</code>, or <code>null</code> if the column is not known.
	 */
	public String getMetric(String collection, String vectorColumn) {
		final Map<String, String> collectionMetrics = collection == null ? null : metrics.get( collection );
		return collectionMetrics == null ? null : collectionMetrics.get( vectorColumn );
	}

	/**
	 * Registers the distance metric by vector column of a collection.
	 */
	public void register(String collection, Map<String, String> vectorMetrics) {
		metrics.put( collection, Map.copyOf( vectorMetrics ) );
	}
}
