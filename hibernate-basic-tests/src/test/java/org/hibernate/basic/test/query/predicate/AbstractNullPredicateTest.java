/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.query.predicate;

import org.hibernate.basic.test.entity.article.AbstractArticleTest;
import org.hibernate.basic.test.entity.article.ArticleFactory;
import org.hibernate.basic.test.entity.article.MappedSuperclassOfArticle;
import org.hibernate.nosql.testing.BasicDialectFeatureChecks;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests the SQL semantics of {@code null} in predicates.
 */
public abstract class AbstractNullPredicateTest<ID, T extends MappedSuperclassOfArticle<ID>>
		extends AbstractArticleTest<ID, T> {

	public AbstractNullPredicateTest(ArticleFactory<ID, T> factory) {
		super( factory );
	}


	@BeforeEach
	public void prepareUnratedArticle(SessionFactoryScope scope) {
		persist( scope, article( 4, "Unrated", null, true, null, "No rating" ) );
	}

	@Test
	public void testNullness(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Unrated" ), titlesWhere( em, "a.rating is null" ) );
			assertEquals( List.of( "Hibernate", "Chroma", "Draft" ), titlesWhere( em, "a.rating is not null" ) );
			assertEquals( List.of( "Hibernate", "Chroma", "Draft" ), titlesWhere( em, "not (a.rating is null)" ) );
			assertEquals( List.of( "Unrated" ), titlesWhere( em, "a.tags is null" ) );
			assertEquals( List.of( "Draft" ), titlesWhere( em, "a.document is null" ) );
			assertEquals( List.of( "Hibernate", "Chroma", "Unrated" ), titlesWhere( em, "a.document is not null" ) );
			assertEquals( List.of( "Hibernate", "Unrated" ), titlesWhere( em, "a.rating is null or a.rating > 3" ) );
			assertEquals( List.of( "Unrated" ), titlesWhere( em, "a.rating is null and a.title = 'Unrated'" ) );
		} );
	}

	@Test
	public void testNullnessAfterUpdate(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			find( em, 4 ).setRating( 2 );
			find( em, 1 ).setRating( null );
			find( em, 2 ).setDocument( null );
			find( em, 3 ).setDocument( "Not a draft anymore" );
		} );
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate" ), titlesWhere( em, "a.rating is null" ) );
			assertEquals( List.of( "Chroma", "Draft", "Unrated" ), titlesWhere( em, "a.rating is not null" ) );
			assertEquals( List.of( "Chroma" ), titlesWhere( em, "a.document is null" ) );
			assertEquals( List.of( "Hibernate", "Draft", "Unrated" ), titlesWhere( em, "a.document is not null" ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUpsertOrMerge.class)
	public void testNullnessAfterUpsert(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			session.upsert( article( 1, "Hibernate", null, true, new String[] { "java" }, null ) );
			session.upsert( article( 4, "Unrated", 2, true, null, "No rating" ) );
		} );
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate" ), titlesWhere( em, "a.rating is null" ) );
			assertEquals( List.of( "Hibernate", "Draft" ), titlesWhere( em, "a.document is null" ) );
			assertEquals( List.of( "Chroma", "Unrated" ), titlesWhere( em, "a.document is not null" ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsMutationQueries.class)
	public void testNullnessInMutationQuery(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 1, em.createMutationQuery( "update " + entityName() + " a set a.rating = null where a.id = :id" )
					.setParameter( "id", id( 2 ) )
					.executeUpdate() );
			assertEquals( List.of( "Chroma", "Unrated" ), titlesWhere( em, "a.rating is null" ) );
			assertEquals( 2, em.createMutationQuery( "delete from " + entityName() + " a where a.rating is null" ).executeUpdate() );
			assertEquals( 2, count( em ) );
		} );
	}

	@Test
	public void testNegatedPredicate(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// A null value is neither equal nor unequal to a value
			assertEquals( List.of( "Chroma", "Draft" ), titlesWhere( em, "a.rating <> 5" ) );
			assertEquals( List.of( "Chroma", "Draft" ), titlesWhere( em, "not (a.rating = 5)" ) );
			assertEquals( List.of( "Draft" ), titlesWhere( em, "a.rating not in (3, 5)" ) );
			assertEquals( List.of( "Hibernate", "Draft" ), titlesWhere( em, "a.rating not between 2 and 4" ) );
		} );
	}

	@Test
	public void testComparisonWithNull(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// A comparison with null is never true
			for ( String operator : List.of( "=", "<>", "<", ">=" ) ) {
				assertEquals( List.of(), titles( where( em, "a.rating " + operator + " :rating" )
						.setParameter( "rating", null, Integer.class ).getResultList() ), operator );
				assertEquals( List.of(), titlesWhere( em, "a.rating " + operator + " null" ), operator );
			}
			assertEquals( List.of(), titles( where( em, "not (a.rating = :rating)" )
					.setParameter( "rating", null, Integer.class ).getResultList() ) );
			assertEquals( List.of( "Draft" ), titles( where( em, "a.rating = :rating or a.title = 'Draft'" )
					.setParameter( "rating", null, Integer.class ).getResultList() ) );
			// Also for the id, which is never null
			assertEquals( List.of(), titles( where( em, "a.id = :id" )
					.setParameter( "id", null ).getResultList() ) );
		} );
	}

	@Test
	public void testDistinctFrom(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Chroma", "Draft", "Unrated" ), titlesWhere( em, "a.rating is distinct from 5" ) );
			assertEquals( List.of( "Hibernate" ), titles( where( em, "a.rating is not distinct from :rating" )
					.setParameter( "rating", 5 ).getResultList() ) );
			// The null-safe comparison with null behaves like a null check
			assertEquals( List.of( "Unrated" ), titles( where( em, "a.rating is not distinct from :rating" )
					.setParameter( "rating", null, Integer.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Chroma", "Draft" ), titles( where( em, "a.rating is distinct from :rating" )
					.setParameter( "rating", null, Integer.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Chroma", "Draft" ), titles( where( em, "not (a.rating is not distinct from :rating)" )
					.setParameter( "rating", null, Integer.class ).getResultList() ) );
			assertEquals( List.of( "Unrated" ), titlesWhere( em, "a.rating is not distinct from null" ) );
			assertEquals( List.of( "Hibernate", "Chroma", "Draft" ), titlesWhere( em, "a.rating is distinct from null" ) );
		} );
	}

	@Test
	public void testInListWithNull(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// A null element can't match for in, and makes not in unknown
			assertEquals( List.of( "Chroma" ), titlesWhere( em, "a.rating in (3, null)" ) );
			assertEquals( List.of(), titlesWhere( em, "a.rating not in (3, null)" ) );
			assertEquals( List.of( "Chroma" ), titles( where( em, "a.rating in (:ratings)" )
					.setParameterList( "ratings", Arrays.asList( 3, null ), Integer.class ).getResultList() ) );
			assertEquals( List.of(), titles( where( em, "a.rating not in (:ratings)" )
					.setParameterList( "ratings", Arrays.asList( 3, null ), Integer.class ).getResultList() ) );
			assertEquals( List.of(), titles( where( em, "a.rating in (:ratings)" )
					.setParameterList( "ratings", Arrays.asList( (Integer) null ), Integer.class ).getResultList() ) );
			assertEquals( List.of(), titles( where( em, "a.rating not in (:ratings)" )
					.setParameterList( "ratings", Arrays.asList( (Integer) null ), Integer.class ).getResultList() ) );
		} );
	}
}
