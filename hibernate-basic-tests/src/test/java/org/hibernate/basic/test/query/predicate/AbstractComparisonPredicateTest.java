/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.query.predicate;

import org.hibernate.basic.test.entity.article.AbstractArticleTest;
import org.hibernate.basic.test.entity.article.ArticleFactory;
import org.hibernate.basic.test.entity.article.MappedSuperclassOfArticle;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

public abstract class AbstractComparisonPredicateTest<ID, T extends MappedSuperclassOfArticle<ID>>
		extends AbstractArticleTest<ID, T> {

	public AbstractComparisonPredicateTest(ArticleFactory<ID, T> factory) {
		super( factory );
	}


	@Test
	public void testComparison(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate" ), titles( where( em, "a.title = :title" )
					.setParameter( "title", "Hibernate" ).getResultList() ) );
			assertEquals( List.of( "Chroma", "Draft" ), titlesWhere( em, "a.title <> 'Hibernate'" ) );
			assertEquals( List.of( "Hibernate", "Chroma" ), titlesWhere( em, "a.rating >= 3" ) );
			assertEquals( List.of( "Draft" ), titles( where( em, "a.rating < :rating" )
					.setParameter( "rating", 3 ).getResultList() ) );
		} );
	}

	@Test
	public void testBetween(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Chroma" ), titlesWhere( em, "a.rating between 2 and 4" ) );
			assertEquals( List.of( "Hibernate", "Draft" ), titlesWhere( em, "a.rating not between 2 and 4" ) );
		} );
	}

	@Test
	public void testInList(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate", "Draft" ), titlesWhere( em, "a.title in ('Hibernate', 'Draft')" ) );
			assertEquals( List.of( "Chroma" ), titlesWhere( em, "a.title not in ('Hibernate', 'Draft')" ) );
			assertEquals( List.of( "Hibernate", "Chroma" ), titles( where( em, "a.rating in (:ratings)" )
					.setParameterList( "ratings", List.of( 3, 5 ) ).getResultList() ) );
			assertEquals( List.of( "Draft" ), titles( where( em, "a.rating not in (:ratings)" )
					.setParameterList( "ratings", List.of( 3, 5 ) ).getResultList() ) );
		} );
	}

	@Test
	public void testIdRestriction(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Chroma" ), titles( where( em, "a.id = :id" )
					.setParameter( "id", id( 2 ) ).getResultList() ) );
			assertEquals( List.of(), titles( where( em, "a.id = :id" )
					.setParameter( "id", id( 42 ) ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Draft" ), titles( where( em, "a.id in (:ids)" )
					.setParameterList( "ids", List.of( id( 1 ), id( 3 ) ) ).getResultList() ) );
			// The id restriction can be combined with other restrictions
			assertEquals( List.of( "Hibernate" ), titles( where( em, "a.id in (:ids) and a.rating > 3" )
					.setParameterList( "ids", List.of( id( 1 ), id( 3 ) ) ).getResultList() ) );
			final List<T> articles = em.findMultiple( factory.getEntityClass(), List.of( id( 1 ), id( 3 ) ) );
			assertEquals( List.of( "Hibernate", "Draft" ), titles( articles ) );
		} );
	}

	@Test
	public void testJunction(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate" ), titlesWhere( em, "a.rating > 3 and a.title <> 'Draft'" ) );
			assertEquals( List.of( "Chroma", "Draft" ), titlesWhere( em, "a.rating = 3 or a.title = 'Draft'" ) );
			assertEquals( List.of( "Hibernate" ), titlesWhere( em, "not (a.rating <= 3 or a.title = 'Draft')" ) );
			assertEquals( List.of( "Chroma", "Draft" ), titlesWhere( em, "not (a.rating > 3 and a.title = 'Hibernate')" ) );
		} );
	}

	@Test
	public void testBoolean(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate", "Chroma" ), titlesWhere( em, "a.published = true" ) );
			assertEquals( List.of( "Draft" ), titlesWhere( em, "a.published = false" ) );
			assertEquals( List.of( "Draft" ), titles( where( em, "a.published = :published" )
					.setParameter( "published", false ).getResultList() ) );
			assertEquals( List.of( "Hibernate" ), titlesWhere( em, "a.rating > 3 and a.published = true" ) );
			// A boolean column can be used as predicate
			assertEquals( List.of( "Hibernate", "Chroma" ), titlesWhere( em, "a.published" ) );
			assertEquals( List.of( "Draft" ), titlesWhere( em, "not a.published" ) );
		} );
	}

	@Test
	public void testLimitAndOffset(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 2, all( em )
					.setMaxResults( 2 ).getResultList().size() );
			assertEquals( 1, all( em )
					.setFirstResult( 2 ).setMaxResults( 2 ).getResultList().size() );
			assertEquals( 1, where( em, "a.rating >= 3" ).setMaxResults( 1 ).getResultList().size() );
		} );
	}
}
