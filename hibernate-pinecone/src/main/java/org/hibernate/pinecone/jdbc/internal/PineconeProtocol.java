/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc.internal;

import com.google.gson.JsonElement;
import org.hibernate.pinecone.jdbc.PineconeCreateIndex;
import org.hibernate.pinecone.jdbc.internal.PineconeConnection.IndexInfo;

import java.sql.SQLException;
import java.util.List;

/**
 * The operations on the records of an index, which the Vectors API and the Documents API of Pinecone
 * implement differently. An index belongs to exactly one of the two APIs.
 */
abstract class PineconeProtocol {

	/**
	 * The maximum number of results that Pinecone returns for a query.
	 */
	static final int MAX_TOP_K = 10_000;

	final PineconeConnection connection;

	PineconeProtocol(PineconeConnection connection) {
		this.connection = connection;
	}

	/**
	 * Creates the index, without waiting for it to become ready.
	 */
	abstract void createIndex(PineconeCreateIndex definition) throws SQLException;

	/**
	 * Stores the records, replacing the records that have the same id.
	 */
	abstract void upsert(IndexInfo index, List<PineconeRecord> records) throws SQLException;

	/**
	 * Applies the changes to the records with the given ids that match the filter, both of which are optional.
	 *
	 * @return the number of records that were changed
	 */
	abstract int update(IndexInfo index, PineconeRecord changes, List<String> ids, JsonElement where) throws SQLException;

	/**
	 * Deletes the records with the given ids that match the filter, both of which are optional.
	 *
	 * @return the number of records that were deleted
	 */
	abstract int delete(IndexInfo index, List<String> ids, JsonElement where) throws SQLException;

	/**
	 * Deletes all records of the index.
	 */
	abstract void truncate(IndexInfo index) throws SQLException;

	/**
	 * Returns the records with the given ids that match the filter, both of which are optional, in no particular order.
	 */
	abstract List<PineconeRecord> find(
			IndexInfo index,
			List<String> ids,
			JsonElement where,
			boolean includeValues,
			boolean includeMetadata) throws SQLException;

	/**
	 * Counts the records with the given ids that match the filter, both of which are optional.
	 */
	abstract long count(IndexInfo index, List<String> ids, JsonElement where) throws SQLException;

	/**
	 * Returns the records with the given ids that match the filter, both of which are optional,
	 * with their score, ordered from the most to the least similar to the vector.
	 *
	 * @param limit The number of records to return, or <code>null</code> for all
	 */
	abstract List<PineconeRecord> search(
			IndexInfo index,
			JsonElement vector,
			List<String> ids,
			JsonElement where,
			Long limit,
			boolean includeValues,
			boolean includeMetadata) throws SQLException;
}
