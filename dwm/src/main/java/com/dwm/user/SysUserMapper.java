package com.dwm.user;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface SysUserMapper {

    @Insert("INSERT INTO dwm.sys_user(username, password_hash, display_name, enabled, global_role, auth_source, must_change_password) "
            + "VALUES(#{user.username}, #{user.passwordHash}, #{user.displayName}, #{user.enabled}, #{user.globalRole}, #{user.authSource}, #{user.mustChangePassword})")
    @Options(useGeneratedKeys = true, keyProperty = "user.id", keyColumn = "id")
    int insert(@Param("user") SysUser user);

    @Select("SELECT * FROM dwm.sys_user WHERE id = #{id}")
    SysUser findById(@Param("id") Long id);

    @Select("SELECT * FROM dwm.sys_user WHERE username = #{username}")
    SysUser findByUsername(@Param("username") String username);

    @Select("SELECT * FROM dwm.sys_user WHERE LOWER(username) = LOWER(#{username})")
    SysUser findByUsernameIgnoreCase(@Param("username") String username);

    @Select("SELECT * FROM dwm.sys_user WHERE display_name IS NOT NULL "
            + "AND LOWER(TRIM(display_name)) = LOWER(#{nickname}) ORDER BY id")
    List<SysUser> findByDisplayName(@Param("nickname") String nickname);

    @Select("SELECT COUNT(*) FROM dwm.sys_user WHERE username = #{username}")
    int countByUsername(@Param("username") String username);

    @Select("SELECT COUNT(*) FROM dwm.sys_user WHERE global_role = 'ADMIN'")
    long countAdmins();

    @Select("SELECT COUNT(*) FROM dwm.sys_user WHERE global_role = 'ADMIN' AND auth_source = 'LOCAL' AND enabled = TRUE")
    long countEnabledLocalAdmins();

    @Select("SELECT * FROM dwm.sys_user ORDER BY id")
    List<SysUser> findAll();

    @Update("UPDATE dwm.sys_user SET password_hash = #{passwordHash}, must_change_password = #{mustChangePassword} WHERE id = #{id}")
    int updatePassword(@Param("id") Long id,
                       @Param("passwordHash") String passwordHash,
                       @Param("mustChangePassword") boolean mustChangePassword);

    @Update("UPDATE dwm.sys_user SET enabled = #{enabled} WHERE id = #{id}")
    int updateEnabled(@Param("id") Long id, @Param("enabled") boolean enabled);

    @Update("UPDATE dwm.sys_user SET global_role = #{globalRole} WHERE id = #{id}")
    int updateGlobalRole(@Param("id") Long id, @Param("globalRole") String globalRole);
}
