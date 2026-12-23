/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.mutation;

import jakarta.persistence.OptimisticLockException;
import org.hibernate.basic.test.entity.article.AbstractArticleTest;
import org.hibernate.basic.test.entity.article.ArticleFactory;
import org.hibernate.basic.test.entity.article.MappedSuperclassOfArticle;
import org.hibernate.nosql.testing.BasicDialectFeatureChecks;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public abstract class AbstractEntityMutationTest<ID, T extends MappedSuperclassOfArticle<ID>>
		extends AbstractArticleTest<ID, T> {

	public AbstractEntityMutationTest(ArticleFactory<ID, T> factory) {
		super( factory );
	}


	@Test
	public void testUpdate(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final T article = find( em, 1 );
			article.setTitle( "Hibernate ORM" );
			article.setRating( null );
			article.setDocument( "Updated document" );
		} );
		scope.inTransaction( em -> {
			final T article = find( em, 1 );
			assertEquals( "Hibernate ORM", article.getTitle() );
			assertNull( article.getRating() );
			assertEquals( "Updated document", article.getDocument() );
			// Untouched values are retained
			assertTrue( article.isPublished() );
			assertArrayEquals( new String[] { "java", "orm" }, article.getTags() );
			// Other entities are not affected
			assertEquals( "Chroma", find( em, 2 ).getTitle() );
		} );
	}

	@Test
	public void testUpdateToNull(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			find( em, 1 ).setDocument( null );
			find( em, 2 ).setTags( null );
			find( em, 3 ).setDocument( "Not a draft anymore" );
		} );
		scope.inTransaction( em -> {
			assertNull( find( em, 1 ).getDocument() );
			assertNull( find( em, 2 ).getTags() );
			assertEquals( "Not a draft anymore", find( em, 3 ).getDocument() );
		} );
	}

	@Test
	public void testRemove(SessionFactoryScope scope) {
		scope.inTransaction( em -> em.remove( find( em, 1 ) ) );
		scope.inTransaction( em -> {
			assertNull( find( em, 1 ) );
			assertEquals( 2, count( em ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsMutationQueries.class)
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsStaleRemoveDetection.class)
	public void testRemoveOfDeletedEntity(SessionFactoryScope scope) {
		assertThrows( OptimisticLockException.class, () -> scope.inTransaction( em -> {
			final T article = find( em, 2 );
			em.createMutationQuery( "delete from " + entityName() + " a where a.id = :id" )
					.setParameter( "id", id( 2 ) )
					.executeUpdate();
			em.remove( article );
		} ) );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUpsertOrMerge.class)
	public void testUpsert(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			// Creates a record
			session.upsert( article( 5, "Upserted", 4, true, new String[] { "new" }, "A new article" ) );
			// Updates an existing record
			session.upsert( article( 1, "Hibernate ORM", null, false, new String[] { "java" }, "Updated" ) );
			// Removes the values of an existing record
			session.upsert( article( 2, "Chroma", 3, true, null, null ) );
		} );
		scope.inTransaction( em -> {
			final T created = find( em, 5 );
			assertEquals( "Upserted", created.getTitle() );
			assertEquals( 4, created.getRating() );
			assertTrue( created.isPublished() );
			assertArrayEquals( new String[] { "new" }, created.getTags() );
			assertEquals( "A new article", created.getDocument() );

			final T updated = find( em, 1 );
			assertEquals( "Hibernate ORM", updated.getTitle() );
			assertNull( updated.getRating() );
			assertFalse( updated.isPublished() );
			assertArrayEquals( new String[] { "java" }, updated.getTags() );
			assertEquals( "Updated", updated.getDocument() );

			final T emptied = find( em, 2 );
			assertEquals( 3, emptied.getRating() );
			assertNull( emptied.getTags() );
			assertNull( emptied.getDocument() );

			assertEquals( 4, count( em ) );
			assertEquals( List.of( "Draft" ), titlesWhere( em, "a.rating = 1" ) );
		} );
	}
}
