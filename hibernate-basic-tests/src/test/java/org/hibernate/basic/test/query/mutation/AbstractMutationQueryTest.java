/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.query.mutation;

import org.hibernate.basic.test.entity.article.AbstractArticleTest;
import org.hibernate.basic.test.entity.article.ArticleFactory;
import org.hibernate.basic.test.entity.article.MappedSuperclassOfArticle;
import org.hibernate.nosql.testing.BasicDialectFeatureChecks;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsMutationQueries.class)
public abstract class AbstractMutationQueryTest<ID, T extends MappedSuperclassOfArticle<ID>>
		extends AbstractArticleTest<ID, T> {

	public AbstractMutationQueryTest(ArticleFactory<ID, T> factory) {
		super( factory );
	}


	@Test
	public void testUpdate(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 2, em.createMutationQuery( "update " + entityName() + " a set a.rating = 10 where a.published = true" )
					.executeUpdate() );
			assertEquals( 1, em.createMutationQuery( "update " + entityName() + " a set a.title = :title where a.id = :id" )
					.setParameter( "id", id( 3 ) )
					.setParameter( "title", "Published draft" ).executeUpdate() );
		} );
		scope.inTransaction( em -> {
			assertEquals( 10, find( em, 1 ).getRating() );
			assertEquals( 10, find( em, 2 ).getRating() );
			assertEquals( 1, find( em, 3 ).getRating() );
			assertEquals( "Published draft", find( em, 3 ).getTitle() );
			// Untouched values are retained
			assertEquals( "Hibernate", find( em, 1 ).getTitle() );
		} );
	}

	@Test
	public void testUpdateToNull(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 1, em.createMutationQuery( "update " + entityName() + " a set a.rating = null where a.id = :id" )
					.setParameter( "id", id( 2 ) )
					.executeUpdate() );
			assertEquals( 1, em.createMutationQuery( "update " + entityName() + " a set a.document = null where a.id = :id" )
					.setParameter( "id", id( 1 ) )
					.executeUpdate() );
		} );
		scope.inTransaction( em -> {
			assertNull( find( em, 2 ).getRating() );
			assertEquals( "Chroma is a vector store for embeddings", find( em, 2 ).getDocument() );
			assertNull( find( em, 1 ).getDocument() );
			assertEquals( 5, find( em, 1 ).getRating() );
		} );
	}

	@Test
	public void testDelete(SessionFactoryScope scope) {
		scope.inTransaction( em -> assertEquals(
				2,
				em.createMutationQuery( "delete from " + entityName() + " a where a.rating >= 3" ).executeUpdate()
		) );
		scope.inTransaction( em -> {
			assertEquals( List.of( "Draft" ), titles(
					all( em ).getResultList() ) );
			assertEquals( 1, em.createMutationQuery( "delete from " + entityName() ).executeUpdate() );
		} );
		scope.inTransaction( em -> assertEquals( 0, count( em ) ) );
	}

	@Test
	public void testDeleteById(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// Only the records that exist are counted
			assertEquals( 0, em.createMutationQuery( "delete from " + entityName() + " a where a.id = :id" )
					.setParameter( "id", id( 42 ) )
					.executeUpdate() );
			assertEquals( 1, em.createMutationQuery( "delete from " + entityName() + " a where a.id in (:ids)" )
					.setParameterList( "ids", List.of( id( 1 ), id( 42 ) ) )
					.executeUpdate() );
		} );
		scope.inTransaction( em -> {
			assertNull( find( em, 1 ) );
			assertEquals( 2, count( em ) );
		} );
	}
}
