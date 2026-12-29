/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.internal;

import org.hibernate.service.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A service of a session factory that knows the index and the distance metric of the tables.
 * <p>
 * Both are only known to the boot model, so the {@link PineconeIntegrator} registers the tables,
 * and the {@link PineconeSqlAstTranslator} looks them up, in order to address the index of a table and to check
 * that a distance function matches the metric of the index that is searched.
 */
public class PineconeIndexMetrics implements Service {

	/**
	 * What is known about a table.
	 *
	 * @param indexName The name of the index that the table is mapped to
	 * @param metric The distance metric of the index i.e. <code>cosine</code>, <code>l2</code> or <code>ip</code>
	 */
	private record TableIndex(String indexName, String metric) {
	}

	private final Map<String, TableIndex> tableIndexes = new ConcurrentHashMap<>();

	/**
	 * The name of the index that the table is mapped to, which is the table name if the table is not known.
	 */
	public String getIndexName(String table) {
		final TableIndex tableIndex = table == null ? null : tableIndexes.get( table );
		return tableIndex == null ? table : tableIndex.indexName();
	}

	/**
	 * The distance metric of the table i.e. <code>cosine</code>, <code>l2</code> or <code>ip</code>,
	 * or <code>null</code> if the table is not known.
	 */
	public String getMetric(String table) {
		final TableIndex tableIndex = table == null ? null : tableIndexes.get( table );
		return tableIndex == null ? null : tableIndex.metric();
	}

	public void register(String table, String indexName, String metric) {
		tableIndexes.put( table, new TableIndex( indexName, metric ) );
	}
}
