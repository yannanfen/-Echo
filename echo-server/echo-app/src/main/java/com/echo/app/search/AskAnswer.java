package com.echo.app.search;

import java.util.List;

/** 问答：answer 是给用户看的一段话，citations 是它能点开的原文依据。 */
public record AskAnswer(String answer, List<SearchHit> citations, boolean grounded, boolean degraded) {
}
