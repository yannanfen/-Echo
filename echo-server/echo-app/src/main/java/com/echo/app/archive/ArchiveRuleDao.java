package com.echo.app.archive;

import java.util.List;

/** 归档规则 DAO（M5 拥有）。 */
public interface ArchiveRuleDao {

    List<ArchiveRule> listAll();

    void insert(ArchiveRule rule);

    void deleteAll();
}
