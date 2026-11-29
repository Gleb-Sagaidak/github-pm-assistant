package cz.cvut.pmassistant.archfixture;

import cz.cvut.pmassistant.github.GitHubClients;

/**
 * Deliberately breaks the rule that only the executor asks the clients for the writer, without naming the writer
 * type: a rule on the type alone would not see it. It is never used and is left out of the real analysis.
 */
public class GetsTheWriter {

	void fetch(GitHubClients clients) {
		clients.writerFor(1L);
	}
}
