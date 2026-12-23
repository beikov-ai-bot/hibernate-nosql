/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.entity.article;

import org.hibernate.Session;
import org.hibernate.nosql.testing.EventualConsistentTestHelper;
import org.hibernate.query.SelectionQuery;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import java.util.Comparator;
import java.util.List;

/**
 * Base class for tests that work on a fixed set of {@link MappedSuperclassOfArticle articles},
 * which are identified through a number that the {@link ArticleFactory} translates to an id.
 */
public abstract class AbstractArticleTest<ID, T extends MappedSuperclassOfArticle<ID>> {

	protected final ArticleFactory<ID, T> factory;

	public AbstractArticleTest(ArticleFactory<ID, T> factory) {
		this.factory = factory;
	}

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		persist( scope, List.of(
				article( 1, "Hibernate", 5, true, new String[] { "java", "orm" },
						"Hibernate is an object relational mapper for Java" ),
				article( 2, "Chroma", 3, true, new String[] { "vector", "search" },
						"Chroma is a vector store for embeddings" ),
				article( 3, "Draft", 1, false, new String[] { "java" }, null )
		) );
	}

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	protected ID id(int number) {
		return factory.createId( number );
	}

	protected T article(int number, String title, Integer rating, boolean published, String[] tags, String document) {
		return factory.createArticle( id( number ), title, rating, published, tags, document );
	}

	protected T find(Session session, int number) {
		return session.find( factory.getEntityClass(), id( number ) );
	}

	protected void persist(SessionFactoryScope scope, T article) {
		persist( scope, List.of( article ) );
	}

	protected void persist(SessionFactoryScope scope, List<T> articles) {
		scope.inTransaction( em -> articles.forEach( em::persist ) );
		for ( T article : articles ) {
			EventualConsistentTestHelper.awaitExisting( scope, factory.getEntityClass(), article.getId() );
		}
	}

	protected String entityName() {
		return factory.getEntityClass().getSimpleName();
	}

	/**
	 * Returns the titles of the articles ordered by id, since not every store is able to order results.
	 */
	protected List<String> titles(List<T> articles) {
		return articles.stream()
				.sorted( Comparator.comparing( this::comparableId ) )
				.map( article -> article.getTitle() )
				.toList();
	}

	@SuppressWarnings("unchecked")
	private Comparable<Object> comparableId(T article) {
		return (Comparable<Object>) article.getId();
	}

	protected SelectionQuery<T> all(Session session) {
		return session.createSelectionQuery( "from " + entityName(), factory.getEntityClass() );
	}

	protected SelectionQuery<T> where(Session session, String predicate) {
		return session.createSelectionQuery(
				"from " + entityName() + " a where " + predicate,
				factory.getEntityClass()
		);
	}

	protected List<String> titlesWhere(Session session, String predicate) {
		return titles( where( session, predicate ).getResultList() );
	}

	protected long count(Session session) {
		return all( session ).getResultList().size();
	}
}
