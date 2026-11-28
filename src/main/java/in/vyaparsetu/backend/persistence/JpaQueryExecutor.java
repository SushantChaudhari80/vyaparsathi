package in.vyaparsetu.backend.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

@Repository
public class JpaQueryExecutor {

    @PersistenceContext
    private EntityManager entityManager;

    public List<Object[]> query(String sql, Object... parameters) {
        List<?> results = createQuery(sql, parameters).getResultList();
        List<Object[]> rows = new ArrayList<>(results.size());
        for (Object result : results) {
            rows.add(result instanceof Object[] values ? values : new Object[]{result});
        }
        return rows;
    }

    public Object value(String sql, Object... parameters) {
        return createQuery(sql, parameters).getSingleResult();
    }

    public long insertAndGetId(String sql, Object... parameters) {
        execute(sql, parameters);
        return ((Number) value("SELECT lastval()")).longValue();
    }

    public int execute(String sql, Object... parameters) {
        return createQuery(sql, parameters).executeUpdate();
    }

    private Query createQuery(String sql, Object... parameters) {
        Query query = entityManager.createNativeQuery(sql);
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        return query;
    }
}
