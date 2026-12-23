/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.entity.article;

public interface ArticleFactory<ID, T extends MappedSuperclassOfArticle<ID>> {

	Class<T> getEntityClass();

	/**
	 * Creates the id for the given number. The ids must be ordered like the numbers.
	 */
	ID createId(int number);

	T createArticle(ID id, String title, Integer rating, boolean published, String[] tags, String document);
}
