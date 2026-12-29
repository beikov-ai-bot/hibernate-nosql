/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc.internal;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * A Pinecone record, or the changes to apply to one.
 */
final class PineconeRecord {
	// Null for changes that apply to the records that a statement selects
	final String id;
	// The dense vector, or null if it is unknown or unchanged
	JsonElement values;
	// The sparse vector as object with indices and values, or null if there is none or it is unknown or unchanged
	JsonElement sparseValues;
	// The metadata, in which a JSON null for a key of changes means that the key is to be removed
	JsonObject metadata;
	// The score of a vector search
	Double score;

	PineconeRecord(String id, JsonElement values, JsonObject metadata) {
		this.id = id;
		this.values = values;
		this.metadata = metadata;
	}
}
