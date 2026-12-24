/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

/**
 * A sort criterion of a {@link WeaviateGet}.
 *
 * @param field The name of a property or {@value WeaviateJsonHelper#ID_KEY} for the id of an object
 * @param descending Whether to sort in descending order
 */
public record WeaviateSort(String field, boolean descending) {
}
