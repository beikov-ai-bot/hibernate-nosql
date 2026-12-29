/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.query.idpredicate;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.hibernate.basic.test.entity.AbstractSimpleEntity;
import org.hibernate.nosql.testing.BasicDialectFeatureChecks;
import org.hibernate.nosql.testing.EventualConsistentTestHelper;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests the different predicates that can be applied to the primary key, in particular the negated ones
 * (HNSQL-23). Three entities A, B and C are persisted, so that a negated predicate that is wrongly handled
 * like its non-negated counterpart produces a different result than the correct one.
 */
public abstract class AbstractIdPredicateTest<ID, T extends AbstractSimpleEntity<ID>> {

	private final Class<T> entityClass;

	protected ID a;
	protected ID b;
	protected ID c;
	protected ID nonExisting;

	protected AbstractIdPredicateTest(Class<T> entityClass) {
		this.entityClass = entityClass;
	}

	/** Returns a distinct id for the given number. 1-3 are used for existing entities, 99 for a non-existing one. */
	protected abstract ID idOf(int n);

	protected abstract T createEntity(ID id, String name);

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		a = idOf( 1 );
		b = idOf( 2 );
		c = idOf( 3 );
		nonExisting = idOf( 99 );
		scope.inTransaction( em -> {
			em.persist( createEntity( a, "A" ) );
			em.persist( createEntity( b, "B" ) );
			em.persist( createEntity( c, "C" ) );
		} );
		EventualConsistentTestHelper.awaitExisting( scope, entityClass, a );
		EventualConsistentTestHelper.awaitExisting( scope, entityClass, b );
		EventualConsistentTestHelper.awaitExisting( scope, entityClass, c );
	}

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	// ---- Helpers ----

	private String entityName() {
		return entityClass.getSimpleName();
	}

	private Set<ID> hql(SessionFactoryScope scope, String where, BiFunction<org.hibernate.query.SelectionQuery<ID>, Object, Object> binder) {
		final Set<ID> result = new HashSet<>();
		scope.inTransaction( em -> {
			final var query = em.createSelectionQuery(
					"select e.id from " + entityName() + " e where " + where, idType() );
			binder.apply( query, null );
			final List<ID> list = query.getResultList();
			result.addAll( list );
			assertEquals( list.size(), result.size(), "Duplicate ids returned" );
		} );
		return result;
	}

	private Set<ID> hql(SessionFactoryScope scope, String where) {
		return hql( scope, where, (q, x) -> null );
	}

	@SuppressWarnings("unchecked")
	private Class<ID> idType() {
		return (Class<ID>) a.getClass();
	}

	private Set<ID> criteria(SessionFactoryScope scope, java.util.function.BiFunction<CriteriaBuilder, Root<T>, Predicate> predicate) {
		final Set<ID> result = new HashSet<>();
		scope.inTransaction( em -> {
			final var cb = em.getCriteriaBuilder();
			final var cq = cb.createQuery( idType() );
			final var root = cq.from( entityClass );
			cq.select( root.get( "id" ) );
			cq.where( predicate.apply( cb, root ) );
			final List<ID> list = em.createSelectionQuery( cq ).getResultList();
			result.addAll( list );
			assertEquals( list.size(), result.size(), "Duplicate ids returned" );
		} );
		return result;
	}

	private Set<ID> remaining(SessionFactoryScope scope) {
		return hql( scope, "e.id is not null" );
	}

	private static <X> Set<X> setOf(X... values) {
		return new HashSet<>( List.of( values ) );
	}

	// ---- Equality / IN (positive controls) ----

	@Test
	public void testEqual(SessionFactoryScope scope) {
		assertEquals( setOf( a ), hql( scope, "e.id = :id", (q, x) -> q.setParameter( "id", a ) ) );
	}

	@Test
	public void testEqualLiteralParameterless(SessionFactoryScope scope) {
		assertEquals( setOf( a ), criteria( scope, (cb, root) -> cb.equal( root.get( "id" ), a ) ) );
	}

	@Test
	public void testIn(SessionFactoryScope scope) {
		assertEquals( setOf( a, b ), hql( scope, "e.id in (:a, :b)", (q, x) -> q.setParameter( "a", a ).setParameter( "b", b ) ) );
	}

	@Test
	public void testInSingleElement(SessionFactoryScope scope) {
		assertEquals( setOf( a ), hql( scope, "e.id in (:a)", (q, x) -> q.setParameter( "a", a ) ) );
	}

	@Test
	public void testInCollectionParameter(SessionFactoryScope scope) {
		assertEquals( setOf( a, b ), hql( scope, "e.id in :ids", (q, x) -> q.setParameter( "ids", List.of( a, b ) ) ) );
	}

	@Test
	public void testInWithNonExisting(SessionFactoryScope scope) {
		assertEquals( setOf( a ), hql( scope, "e.id in :ids", (q, x) -> q.setParameter( "ids", List.of( a, nonExisting ) ) ) );
	}

	@Test
	public void testIsNotDistinctFrom(SessionFactoryScope scope) {
		assertEquals( setOf( a ), hql( scope, "e.id is not distinct from :id", (q, x) -> q.setParameter( "id", a ) ) );
	}

	// ---- Negated predicates (HNSQL-23) ----

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotEqual(SessionFactoryScope scope) {
		assertEquals( setOf( b, c ), hql( scope, "e.id <> :id", (q, x) -> q.setParameter( "id", a ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotEqualBangSyntax(SessionFactoryScope scope) {
		assertEquals( setOf( b, c ), hql( scope, "e.id != :id", (q, x) -> q.setParameter( "id", a ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotEqualCriteria(SessionFactoryScope scope) {
		assertEquals( setOf( b, c ), criteria( scope, (cb, root) -> cb.notEqual( root.get( "id" ), a ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotEqualNonExisting(SessionFactoryScope scope) {
		assertEquals( setOf( a, b, c ), hql( scope, "e.id <> :id", (q, x) -> q.setParameter( "id", nonExisting ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotIn(SessionFactoryScope scope) {
		assertEquals( setOf( c ), hql( scope, "e.id not in (:a, :b)", (q, x) -> q.setParameter( "a", a ).setParameter( "b", b ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotInSingleElement(SessionFactoryScope scope) {
		assertEquals( setOf( b, c ), hql( scope, "e.id not in (:a)", (q, x) -> q.setParameter( "a", a ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotInAllIds(SessionFactoryScope scope) {
		assertEquals( setOf(), hql( scope, "e.id not in :ids", (q, x) -> q.setParameter( "ids", List.of( a, b, c ) ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotInCollectionParameter(SessionFactoryScope scope) {
		assertEquals( setOf( c ), hql( scope, "e.id not in :ids", (q, x) -> q.setParameter( "ids", List.of( a, b ) ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotInNonExisting(SessionFactoryScope scope) {
		assertEquals( setOf( a, b, c ), hql( scope, "e.id not in :ids", (q, x) -> q.setParameter( "ids", List.of( nonExisting ) ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotInCriteria(SessionFactoryScope scope) {
		assertEquals( setOf( c ), criteria( scope, (cb, root) -> cb.not( root.get( "id" ).in( a, b ) ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testIsDistinctFrom(SessionFactoryScope scope) {
		assertEquals( setOf( b, c ), hql( scope, "e.id is distinct from :id", (q, x) -> q.setParameter( "id", a ) ) );
	}

	// ---- Negation applied from the outside ----

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotOfEqual(SessionFactoryScope scope) {
		assertEquals( setOf( b, c ), hql( scope, "not (e.id = :id)", (q, x) -> q.setParameter( "id", a ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotOfNotEqual(SessionFactoryScope scope) {
		assertEquals( setOf( a ), hql( scope, "not (e.id <> :id)", (q, x) -> q.setParameter( "id", a ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotOfIn(SessionFactoryScope scope) {
		assertEquals( setOf( c ), hql( scope, "not (e.id in (:a, :b))", (q, x) -> q.setParameter( "a", a ).setParameter( "b", b ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotOfNotIn(SessionFactoryScope scope) {
		assertEquals( setOf( a, b ), hql( scope, "not (e.id not in (:a, :b))", (q, x) -> q.setParameter( "a", a ).setParameter( "b", b ) ) );
	}

	// ---- Combination with other predicates ----

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testOrOfEquals(SessionFactoryScope scope) {
		assertEquals( setOf( a, b ), hql( scope, "e.id = :a or e.id = :b", (q, x) -> q.setParameter( "a", a ).setParameter( "b", b ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testEqualAndNotEqual(SessionFactoryScope scope) {
		assertEquals( setOf( a ), hql( scope, "e.id = :a and e.id <> :b", (q, x) -> q.setParameter( "a", a ).setParameter( "b", b ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotEqualAndNotEqual(SessionFactoryScope scope) {
		assertEquals( setOf( c ), hql( scope, "e.id <> :a and e.id <> :b", (q, x) -> q.setParameter( "a", a ).setParameter( "b", b ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotEqualOrNotEqual(SessionFactoryScope scope) {
		assertEquals( setOf( a, b, c ), hql( scope, "e.id <> :a or e.id <> :b", (q, x) -> q.setParameter( "a", a ).setParameter( "b", b ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotInAndNonIdPredicate(SessionFactoryScope scope) {
		assertEquals( setOf( c ), hql( scope, "e.id not in (:a, :b) and e.name = 'C'", (q, x) -> q.setParameter( "a", a ).setParameter( "b", b ) ) );
		assertEquals( setOf(), hql( scope, "e.id not in (:a, :b) and e.name = 'A'", (q, x) -> q.setParameter( "a", a ).setParameter( "b", b ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testNotEqualAndNonIdPredicate(SessionFactoryScope scope) {
		assertEquals( setOf( b ), hql( scope, "e.id <> :a and e.name = 'B'", (q, x) -> q.setParameter( "a", a ) ) );
	}

	// ---- Non-id columns must not be affected ----

	@Test
	public void testNameNotEqual(SessionFactoryScope scope) {
		assertEquals( setOf( b, c ), hql( scope, "e.name <> 'A'" ) );
	}

	@Test
	public void testNameNotIn(SessionFactoryScope scope) {
		assertEquals( setOf( c ), hql( scope, "e.name not in ('A', 'B')" ) );
	}

	// ---- Mutations ----

	@Test
	public void testDeleteEqual(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 1, em.createMutationQuery( "delete from " + entityName() + " e where e.id = :id" )
					.setParameter( "id", a ).executeUpdate() );
		} );
		assertEquals( setOf( b, c ), remaining( scope ) );
	}

	@Test
	public void testDeleteIn(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 2, em.createMutationQuery( "delete from " + entityName() + " e where e.id in :ids" )
					.setParameter( "ids", List.of( a, b ) ).executeUpdate() );
		} );
		assertEquals( setOf( c ), remaining( scope ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testDeleteNotEqual(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 2, em.createMutationQuery( "delete from " + entityName() + " e where e.id <> :id" )
					.setParameter( "id", a ).executeUpdate() );
		} );
		assertEquals( setOf( a ), remaining( scope ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testDeleteNotIn(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 1, em.createMutationQuery( "delete from " + entityName() + " e where e.id not in :ids" )
					.setParameter( "ids", List.of( a, b ) ).executeUpdate() );
		} );
		assertEquals( setOf( a, b ), remaining( scope ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testDeleteIsDistinctFrom(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 2, em.createMutationQuery( "delete from " + entityName() + " e where e.id is distinct from :id" )
					.setParameter( "id", a ).executeUpdate() );
		} );
		assertEquals( setOf( a ), remaining( scope ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsPartialUpdate.class)
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testUpdateNotEqual(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 2, em.createMutationQuery( "update " + entityName() + " e set e.name = 'updated' where e.id <> :id" )
					.setParameter( "id", a ).executeUpdate() );
		} );
		assertEquals( setOf( b, c ), hql( scope, "e.name = 'updated'" ) );
		assertEquals( setOf( a ), hql( scope, "e.name <> 'updated'" ) );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsPartialUpdate.class)
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsIdFilters.class)
	public void testUpdateNotIn(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 1, em.createMutationQuery( "update " + entityName() + " e set e.name = 'updated' where e.id not in :ids" )
					.setParameter( "ids", List.of( a, b ) ).executeUpdate() );
		} );
		assertEquals( setOf( c ), hql( scope, "e.name = 'updated'" ) );
	}
}
