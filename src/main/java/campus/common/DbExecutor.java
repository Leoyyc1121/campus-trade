package campus.common;

import java.util.List;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.stereotype.Component;

/** 唯一的 MyBatis 执行入口。调用者提供映射名，事务归业务控制类管理。 */
@Component
public class DbExecutor {
    private final SqlSessionTemplate session;
    public DbExecutor(SqlSessionTemplate session) { this.session = session; }
    public <T> T selectOne(String key, Object args) { return session.selectOne(key, args); }
    public <T> List<T> selectList(String key, Object args) { return session.selectList(key, args); }
    public int insert(String key, Object args) { return session.insert(key, args); }
    public int update(String key, Object args) { return session.update(key, args); }
    public int delete(String key, Object args) { return session.delete(key, args); }
}
