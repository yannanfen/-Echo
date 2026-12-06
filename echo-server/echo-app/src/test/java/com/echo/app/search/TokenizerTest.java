package com.echo.app.search;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TokenizerTest {

    @Test
    void splitsChineseIntoBigrams() {
        assertThat(Tokenizer.tokenize("报销流程")).containsExactly("报销", "销流", "流程");
    }

    @Test
    void keepsSingleChineseRunAsOneCharacterWhenShort() {
        assertThat(Tokenizer.tokenize("钱")).containsExactly("钱");
    }

    @Test
    void lowercasesAsciiWordsAndDropsSingleLetters() {
        assertThat(Tokenizer.tokenize("Q3 Review Meeting")).containsExactly("q3", "review", "meeting");
    }

    @Test
    void mixesChineseAndLatinByScript() {
        assertThat(Tokenizer.tokenize("灰度v2.1")).containsExactly("灰度", "v2");
    }

    @Test
    void blankInputYieldsNoTokens() {
        assertThat(Tokenizer.tokenize("   ")).isEmpty();
        assertThat(Tokenizer.tokenize(null)).isEmpty();
    }

    @Test
    void punctuationOnlyYieldsNoTokens() {
        assertThat(Tokenizer.tokenize("，。！？ ")).isEmpty();
    }

    @Test
    void tokenListIsUsableWithDaoTfMap() {
        List<String> tokens = Tokenizer.tokenize("本周上线灰度发布");
        assertThat(tokens).isNotEmpty().allSatisfy(t -> assertThat(t).isNotBlank());
    }
}
