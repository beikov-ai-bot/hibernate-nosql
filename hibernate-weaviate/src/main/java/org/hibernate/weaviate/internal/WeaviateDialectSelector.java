/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.internal;

import org.hibernate.boot.registry.selector.spi.DialectSelector;
import org.hibernate.dialect.Dialect;
import org.hibernate.weaviate.WeaviateDialect;

public class WeaviateDialectSelector implements DialectSelector {

	@Override
	public Class<? extends Dialect> resolve(String name) {
		return "Weaviate".equals(name) ? WeaviateDialect.class : null;
	}
}
