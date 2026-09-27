package io.plotnik.piserver.freewriting.dao;

import java.util.List;
import org.apache.ibatis.annotations.*;

public interface KeywordMapper {
    @Select("SELECT name FROM tags ORDER BY name")
    List<String> names();

    @Select("SELECT EXISTS(SELECT 1 FROM tags WHERE name=#{name})")
    boolean isTag(String name);

    @Select("SELECT alias FROM keyword_aliases ORDER BY alias")
    List<String> aliases();

    @Select("SELECT canonical_name FROM keyword_aliases WHERE alias = #{name}")
    String target(String name);

    @Select("SELECT id FROM entries WHERE diary_date = #{date}")
    List<Long> entries(String date);

    @Select("SELECT DISTINCT t.name FROM entries e JOIN entry_tags et ON et.entry_id=e.id JOIN tags t ON t.id=et.tag_id WHERE e.diary_date=#{date} ORDER BY t.name")
    List<String> noteTags(String date);

    @Select("SELECT DISTINCT e.diary_date FROM entries e JOIN entry_tags et ON et.entry_id=e.id JOIN tags t ON t.id=et.tag_id WHERE t.name=#{name} ORDER BY e.diary_date")
    List<String> dates(String name);

    @Insert("INSERT INTO tags(name) VALUES(#{name}) ON CONFLICT(name) DO NOTHING")
    void ensureTag(String name);

    @Delete("DELETE FROM entry_tags WHERE entry_id=#{id}")
    void clear(long id);

    @Insert("INSERT INTO entry_tags(entry_id,tag_id) SELECT #{id},id FROM tags WHERE name=#{name}")
    void assign(@Param("id") long id, @Param("name") String name);
}
