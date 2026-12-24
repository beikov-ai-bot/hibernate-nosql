/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.internal;

import org.hibernate.service.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A service of a session factory that knows the distance metric of the collections.
 * <p>
 * The metric of a collection is only known to the boot model, so the {@link ChromaIntegrator}
 * registers the collections, and the {@link ChromaSqlAstTranslator} looks them up, in order to check
 * that a distance function matches the metric of the collection that is searched.
 */
public class ChromaCollectionMetrics implements Service {

	private final Map<String, String> metrics = new ConcurrentHashMap<>();

	/**
	 * The distance metric of the collection i.e. <code>cosine</code>, <code>l2</code> or <code>ip</code>,
	 * or <code>null</code> if the collection is not known.
	 */
	public String getMetric(String collection) {
		return collection == null ? null : metrics.get( collection );
	}

	public void register(String collection, String metric) {
		metrics.put( collection, metric );
	}
}
