package com.akatsuki.keren_job.store;

import java.util.List;

/** Runs one parameterised SQL statement and returns its rows. */
@FunctionalInterface
public interface SqlExecutor {

    List<List<Object>> execute(String sql, List<Object> args);
}
