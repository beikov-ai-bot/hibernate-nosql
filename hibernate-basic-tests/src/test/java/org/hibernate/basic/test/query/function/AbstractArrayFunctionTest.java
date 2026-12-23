/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.query.function;

import org.hibernate.basic.test.entity.article.AbstractArticleTest;
import org.hibernate.basic.test.entity.article.ArticleFactory;
import org.hibernate.basic.test.entity.article.MappedSuperclassOfArticle;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsStructuralArrays.class)
public abstract class AbstractArrayFunctionTest<ID, T extends MappedSuperclassOfArticle<ID>>
		extends AbstractArticleTest<ID, T> {

	public AbstractArrayFunctionTest(ArticleFactory<ID, T> factory) {
		super( factory );
	}


	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayContains.class)
	public void testArrayContains(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate", "Draft" ), titlesWhere( em, "array_contains(a.tags, 'java')" ) );
			assertEquals( List.of( "Chroma" ), titles( where( em, "array_contains(a.tags, :tag)" )
					.setParameter( "tag", "search" ).getResultList() ) );
			assertEquals( List.of( "Chroma" ), titles( where( em, "not array_contains(a.tags, :tag)" )
					.setParameter( "tag", "java" ).getResultList() ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayContains.class)
	public void testArrayContainsOnNull(SessionFactoryScope scope) {
		persist( scope, article( 4, "Untagged", 2, true, null, "No tags" ) );
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate", "Draft" ), titlesWhere( em, "array_contains(a.tags, 'java')" ) );
			// A null array neither contains nor does not contain an element
			assertEquals( List.of( "Chroma" ), titlesWhere( em, "not array_contains(a.tags, 'java')" ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayIncludes.class)
	public void testArrayIncludes(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate" ), titles( where( em, "array_includes(a.tags, :tags)" )
					.setParameter( "tags", new String[] { "java", "orm" } ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Draft" ), titles( where( em, "array_includes(a.tags, :tags)" )
					.setParameter( "tags", new String[] { "java" } ).getResultList() ) );
			assertEquals( List.of( "Chroma", "Draft" ), titles( where( em, "not array_includes(a.tags, :tags)" )
					.setParameter( "tags", new String[] { "java", "orm" } ).getResultList() ) );
			// The elements must all be included, even if the predicate is part of a disjunction
			assertEquals( List.of( "Hibernate", "Chroma" ),
					titles( where( em, "a.title = 'Chroma' or array_includes(a.tags, :tags)" )
							.setParameter( "tags", new String[] { "java", "orm" } ).getResultList() ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayIntersects.class)
	public void testArrayIntersects(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate", "Chroma" ), titles( where( em, "array_intersects(a.tags, :tags)" )
					.setParameter( "tags", new String[] { "orm", "search" } ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Chroma" ),
					titlesWhere( em, "array_intersects(a.tags, array('orm', 'search'))" ) );
			assertEquals( List.of( "Draft" ), titles( where( em, "not array_intersects(a.tags, :tags)" )
					.setParameter( "tags", new String[] { "orm", "search" } ).getResultList() ) );
			// A single element suffices, even if the predicate is part of a conjunction
			assertEquals( List.of( "Hibernate" ),
					titles( where( em, "a.title <> 'Chroma' and array_intersects(a.tags, :tags)" )
							.setParameter( "tags", new String[] { "orm", "search" } ).getResultList() ) );
		} );
	}
}
