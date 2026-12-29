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

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Tests pattern matching on the {@code document} column, which is the only column that document stores can match.
 */
@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsLike.class)
public abstract class AbstractLikePredicateTest<ID, T extends MappedSuperclassOfArticle<ID>>
		extends AbstractArticleTest<ID, T> {

	public AbstractLikePredicateTest(ArticleFactory<ID, T> factory) {
		super( factory );
	}


	@BeforeEach
	public void prepareSpecialArticle(SessionFactoryScope scope) {
		persist( scope, article( 4, "Special", 2, true, null, "100% of [a.b]\nare (x_y) + z?" ) );
	}

	@Test
	public void testContains(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Chroma" ), titlesWhere( em, "a.document like '%vector store%'" ) );
			assertEquals( List.of( "Hibernate", "Chroma" ), titlesWhere( em, "a.document like '% is %'" ) );
			assertEquals( List.of(), titlesWhere( em, "a.document like '%VECTOR STORE%'" ) );
			// Can be combined with other restrictions
			assertEquals( List.of( "Chroma" ), titlesWhere( em, "a.document like '% is %' and a.rating < 5" ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsArbitraryLikePatterns.class)
	public void testPattern(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// A pattern that matches everything does not match a null document
			assertEquals( List.of( "Hibernate", "Chroma", "Special" ), titlesWhere( em, "a.document like '%'" ) );
			assertEquals( List.of( "Hibernate" ), titlesWhere( em, "a.document like 'Hibernate%'" ) );
			assertEquals( List.of( "Chroma" ), titlesWhere( em, "a.document like '%embeddings'" ) );
			assertEquals( List.of( "Chroma" ), titlesWhere( em, "a.document like 'Chroma%vector%embeddings'" ) );
			assertEquals( List.of( "Hibernate" ), titlesWhere( em, "a.document like '_ibernate is%'" ) );
			assertEquals( List.of(), titlesWhere( em, "a.document like 'ibernate%'" ) );
			assertEquals( List.of(), titlesWhere( em, "a.document like 'Hibernate'" ) );
			assertEquals( List.of(), titlesWhere( em, "a.document like 'HIBERNATE%'" ) );
			// A null value does not match any pattern
			assertEquals( List.of( "Hibernate", "Chroma", "Special" ), titlesWhere( em, "a.document like '%'" ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsArbitraryLikePatterns.class)
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsLikeOnSpecialCharacters.class)
	public void testSpecialCharacters(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// Wildcards also match line breaks and regular expression characters are matched literally
			assertEquals( List.of( "Special" ), titlesWhere( em, "a.document like '100%z?'" ) );
			assertEquals( List.of( "Special" ), titlesWhere( em, "a.document like '%[a.b]_are (x_y) + z?'" ) );
			assertEquals( List.of(), titlesWhere( em, "a.document like '%[a_b]%(x.y)%'" ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsArbitraryLikePatterns.class)
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsLikeOnSpecialCharacters.class)
	public void testEscape(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Special" ), titlesWhere( em, "a.document like '100!% of%' escape '!'" ) );
			assertEquals( List.of(), titlesWhere( em, "a.document like '%100!_%' escape '!'" ) );
			assertEquals( List.of( "Special" ), titlesWhere( em, "a.document like '%(x!_y)%' escape '!'" ) );
			assertEquals( List.of(), titlesWhere( em, "a.document like '%(x!_y)' escape '!'" ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsCaseInsensitiveLike.class)
	public void testCaseInsensitive(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate" ), titlesWhere( em, "a.document ilike 'HIBERNATE%'" ) );
			assertEquals( List.of( "Chroma" ), titlesWhere( em, "a.document ilike '%VECTOR STORE%'" ) );
			assertEquals( List.of( "Chroma", "Special" ), titlesWhere( em, "a.document not ilike 'hibernate%'" ) );
		} );
	}

	@Test
	public void testNegation(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// The negation does not match a null value
			assertEquals( List.of( "Hibernate", "Special" ), titlesWhere( em, "a.document not like '%vector store%'" ) );
			assertEquals( List.of( "Chroma", "Special" ), titlesWhere( em, "a.document not like '%Java%'" ) );
		} );
	}

	@Test
	public void testParameter(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate" ), titles( where( em, "a.document like :pattern" )
					.setParameter( "pattern", "%relational%" ).getResultList() ) );
			assertEquals( List.of( "Chroma", "Special" ), titles( where( em, "a.document not like :pattern" )
					.setParameter( "pattern", "%Java%" ).getResultList() ) );
			// A pattern that only consists of wildcards matches everything but null
			assertEquals( List.of( "Hibernate", "Chroma", "Special" ), titles( where( em, "a.document like :pattern" )
					.setParameter( "pattern", "%" ).getResultList() ) );
			assertEquals( List.of(), titles( where( em, "a.document not like :pattern" )
					.setParameter( "pattern", "%" ).getResultList() ) );
			// A null pattern does not match anything
			assertEquals( List.of(), titles( where( em, "a.document like :pattern" )
					.setParameter( "pattern", null, String.class ).getResultList() ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsLikeOnSpecialCharacters.class)
	public void testEscapeParameter(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// The escape character can be a parameter as well
			assertEquals( List.of( "Special" ), titles( where( em, "a.document like :pattern escape :escape" )
					.setParameter( "pattern", "100!% of%" ).setParameter( "escape", '!' ).getResultList() ) );
			assertEquals( List.of(), titles( where( em, "a.document like :pattern escape :escape" )
					.setParameter( "pattern", "%100!_%" ).setParameter( "escape", '!' ).getResultList() ) );
			assertEquals( List.of( "Special" ), titles( where( em, "a.document like '%(x#_y)%' escape :escape" )
					.setParameter( "escape", '#' ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Chroma" ), titles( where( em, "a.document not like :pattern escape :escape" )
					.setParameter( "pattern", "100!%%" ).setParameter( "escape", '!' ).getResultList() ) );
			// A null escape character does not match anything
			assertEquals( List.of(), titles( where( em, "a.document like '%Java%' escape :escape" )
					.setParameter( "escape", null, Character.class ).getResultList() ) );
		} );
	}

	@Test
	public void testRemovedValue(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			find( em, 1 ).setDocument( null );
			find( em, 4 ).setDocument( null );
			find( em, 3 ).setDocument( "Not a draft anymore" );
		} );
		scope.inTransaction( em -> {
			// A removed value does not match any pattern
			assertEquals( List.of( "Chroma", "Draft" ), titlesWhere( em, "a.document like '% a %'" ) );
			assertEquals( List.of( "Draft" ), titlesWhere( em, "a.document not like '%vector%'" ) );
			assertNull( em.createSelectionQuery(
							"select a.document from " + entityName() + " a where a.id = :id",
							String.class
					)
					.setParameter( "id", id( 1 ) )
					.getSingleResult() );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRegexpLike.class)
	public void testRegexpLike(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate", "Chroma" ),
					titlesWhere( em, "regexp_like(a.document, '^(Hibernate|Chroma) is')" ) );
			assertEquals( List.of( "Chroma" ), titlesWhere( em, "regexp_like(a.document, 'vector +store')" ) );
		} );
	}
}
