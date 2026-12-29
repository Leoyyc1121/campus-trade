package campus.account;

import campus.common.*;
import java.util.*;
import org.springframework.stereotype.Repository;
import static campus.common.Support.*;

interface AccountMapper {
    User bySubject(String subject);
    User byUser(String user);
    UserProfile profile(String user);
    List<UserProfile> profiles(Collection<String> ids);
    int insertAccount(User user);
    int insertSession(LoginSession s);
    List<Notification> pending(int limit);
    List<Map<String,Object>> findInbox(String userId);
    int saveProfile(UserProfile profile);
    int saveNotice(Notification item);
    <T> T one(String key,Object args);
    int write(String key,Object args);
}

@Repository
class AccountMapperImpl implements AccountMapper {
    private final DbExecutor db;
    AccountMapperImpl(DbExecutor db){this.db=db;}
    public <T> T one(String key,Object args){return db.selectOne("Account."+key,args);}
    public int write(String key,Object args){return db.update("Account."+key,args);}
    public User bySubject(String subject){return one("bySubject",subject);}
    public User byUser(String user){return one("byUser",user);}
    public UserProfile profile(String user){return one("profile",user);}
    public List<UserProfile> profiles(Collection<String> ids){return db.selectList("Account.profiles",map("ids",ids));}
    public int insertAccount(User u){return db.insert("Account.insertAccount",u);}
    public int insertSession(LoginSession s){return db.insert("Account.insertSession",s);}
    public List<Notification> pending(int limit){return db.selectList("Account.pending",limit);}
    public List<Map<String,Object>> findInbox(String user){return db.selectList("Account.inbox",user);}
    public int saveProfile(UserProfile p){return write("saveProfile",p);}
    public int saveNotice(Notification n){return db.insert("Account.saveNotice",n);}
}
