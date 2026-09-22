// IBUserManagerService.aidl
package top.niunaijun.blackbox.core.system.user;

// Declare any non-default types here with import statements
import top.niunaijun.blackbox.core.system.user.BUserInfo;
import java.util.List;


interface IBUserManagerService {
    BUserInfo getUserInfo(int userId);
    boolean exists(int userId);
    BUserInfo createUser(int userId);
    List<BUserInfo> getUsers();
    void deleteUser(int userId);
    boolean deleteUserIfMatches(int userId, long createTime, boolean onlyIfEmpty);
    boolean renameUser(int userId, long createTime, String name);
}
