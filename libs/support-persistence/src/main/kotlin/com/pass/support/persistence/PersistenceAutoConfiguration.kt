package com.pass.support.persistence

import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.EntityManagerFactory
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.orm.jpa.SharedEntityManagerCreator

/** Provides QueryDSL's JPAQueryFactory for the harder queries. Plain lookups stay on Spring Data JPA repositories. */
@AutoConfiguration(after = [HibernateJpaAutoConfiguration::class])
class PersistenceAutoConfiguration {
    // The shared EntityManager joins whatever transaction is running, like @PersistenceContext injection.
    @Bean
    @ConditionalOnBean(EntityManagerFactory::class)
    @ConditionalOnMissingBean
    fun jpaQueryFactory(factory: EntityManagerFactory): JPAQueryFactory =
        JPAQueryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory))
}
