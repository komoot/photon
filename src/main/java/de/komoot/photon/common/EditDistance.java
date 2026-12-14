package de.komoot.photon.common;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;


@NullMarked
public class EditDistance {
    private static final int WORD_SKIP_DISTANCE = 3;
    private static final int PREFIX_DISTANCE = 1;
    private static final int COMMA_DISTANCE = 5;
    private static final int INF_DISTANCE = 100;

    public record Match(int dist, int start, int end) {

        public Match min(@Nullable Match m) {
            return (m == null || this.dist <= m.dist) ? this : m;
        }
    }

    static int costSubstitution(char c1, char c2) {
        if (c1 == c2) {
            return 0;
        }
        if (c1 == '\u0308'  && c2 == 'e') {
            return 1;
        }
        return c2 == ',' || c1 == ',' ? COMMA_DISTANCE : 2;
    }

    static int costDelete(char c) {
        if (c == ',') {
            return COMMA_DISTANCE;
        }
        if (c == ' ' || Character.getType(c) == Character.NON_SPACING_MARK) {
            return 1;
        }
        return 2;
    }

    static int costInsert(char c)
    {
        if (c == ',') {
            return COMMA_DISTANCE;
        }
        return c == ' ' ? 1 : 2;
    }

    static int costTransposition(char c1, char c2) {
        if (c1 == ',' || c2 == ',') {
            return COMMA_DISTANCE;
        }

        return c1 == c2 ? 0 : 3;
    }

    /** Compute the edit distance between the query and term,
     *  where query may constitute a prefix of term.
     */
    static public int prefixDistance(String query, String term) {
        if (query.equals(term)) {
            return 0;
        }

        int qLen = query.length();
        int tLen = term.length();
        var costs = new int[3][tLen + 1];

        costs[1][0] = 0;
        for (int i = 0; i < tLen; ++i) {
            costs[1][i + 1] = costs[1][i] + costDelete(term.charAt(i));
        }

        for (int i = 0; i < qLen; ++i) {
            var qChar = query.charAt(i);
            costs[0][0] = costs[1][0] + costInsert(qChar);

            for (int j = 0; j < tLen; ++j) {
                var tChar = term.charAt(j);

                int cost = costs[1][j] + costSubstitution(tChar, qChar);
                cost = Integer.min(cost, costs[1][j + 1] + costInsert(qChar));
                cost = Integer.min(cost, costs[0][j] + costDelete(tChar));

                if (i > 0 && j > 0 && tChar != qChar
                    && term.charAt(j - 1) == qChar && query.charAt(i - 1) == tChar) {
                    cost = Integer.min(cost, costs[2][j - 1] + costTransposition(qChar, tChar));
                }
                costs[0][j + 1] = cost;
            }

            if (i < qLen - 1) {
                var temp = costs[2];
                costs[2] = costs[1];
                costs[1] = costs[0];
                costs[0] = temp;
            }
        }

        var minVal = costs[0][tLen];
        for (int i = 0; i < tLen && minVal > PREFIX_DISTANCE; ++i) {
            var dist = 2 * costs[0][i] + PREFIX_DISTANCE;
            if (term.charAt(i) != ' ' && term.charAt(i) != ',') {
                dist += PREFIX_DISTANCE;
            }
            if (dist < minVal) {
                minVal = dist;
            }
        }

        return minVal;
    }

    /** Compute the minimum edit distance for a term appearing somewhere
     *  in the query.
     *  <p/>
     *  When fullSearch is false, then query is assumed to be unfinished,
     *  i.e. the last word may match partially with term.
     *  <p/>
     *  When exact is set then only differences in spaces and accents are allowed.
     */
    static public Match inQueryDistance(String query, String term, boolean fullSearch, boolean exact) {
        int qLen = query.length();
        int tLen = term.length();

        var matrix = exact ? new DistanceMatrixExact(term) : new DistanceMatrix(term);
        Match minMatch = null;

        for (int i = 0; i < qLen; ++i) {
            var qChar = query.charAt(i);
            var isQSpace = qChar == ' ' || qChar == ',';

            if (isQSpace) {
                matrix.setCurrentFromSpace(i + 1);
            } else {
                matrix.setCurrentToInf();
            }

            for (var j = 0; j < tLen; ++j) {
                var tChar = term.charAt(j);

                matrix.trySubstitute(j + 1, tChar, qChar);
                matrix.tryInsert(j + 1, qChar);
                matrix.tryDelete(j + 1, tChar);
                matrix.tryTranspose(j + 1, term, i + 1, query);
                matrix.trySkipWords(j + 1);
            }

            if (isQSpace) {
                minMatch = matrix.getFinalMatch(1, i).min(minMatch);
                if (minMatch.dist == 0) {
                    return minMatch;
                }
            }

            if (i < qLen - 1) {
                matrix.rotate();
            }
        }

        minMatch = matrix.getFinalMatch(0, qLen).min(minMatch);
        if (minMatch.dist == 0) {
            return minMatch;
        }

        return fullSearch ? minMatch : matrix.minPrefixDist(minMatch, qLen);
    }

    private static class DistanceMatrix {
        private final int[][] costs;
        private final int[][] starts;
        private final int lineLen;
        private final int[] spaceLine;

        protected DistanceMatrix(int numLines, String term) {
            this.lineLen = term.length() + 1;
            this.costs = new int[numLines][lineLen];
            this.starts = new int[numLines][lineLen];

            fillSpaces(term);
            this.spaceLine = Arrays.copyOf(costs[1], lineLen);

            Arrays.fill(this.starts[1], 0);
        }

        public DistanceMatrix(String term) {
            this(3, term);
        }

        public void rotate() {
            var lastLine = costs.length - 1;

            int[] temp = costs[lastLine];
            System.arraycopy(costs, 0, costs, 1, lastLine);
            costs[0] = temp;

            temp = starts[lastLine];
            System.arraycopy(starts, 0, starts, 1, lastLine);
            starts[0] = temp;
        }

        public Match getFinalMatch(int line, int end) {
            return new Match(costs[line][lineLen - 1], starts[line][lineLen - 1], end);
        }

        public Match minPrefixDist(Match current, int end) {
            var minDist = current;
            for (int i = lineLen - 2; i > 0 && minDist.dist > PREFIX_DISTANCE; --i) {
                var dist = costs[0][i] + PREFIX_DISTANCE;
                if (spaceLine[i + 1] >= INF_DISTANCE) {
                    dist += PREFIX_DISTANCE;
                }
                if (dist < minDist.dist) {
                    minDist = new Match(dist, starts[0][i], end);
                }
            }
            return minDist;
        }

        public void setCurrentFromSpace(int start) {
            System.arraycopy(spaceLine, 0, costs[0], 0, lineLen);
            Arrays.fill(starts[0], start);
        }

        public void setCurrentToInf() {
            Arrays.fill(costs[0], INF_DISTANCE);
            starts[0][0] = starts[1][0];
        }

        public void trySubstitute(int pos, char termChar, char queryChar) {
            replaceIfLess(pos, costSubstitution(termChar, queryChar), 1, pos -1);
        }

        public void tryInsert(int pos, char queryChar) {
            replaceIfLess(pos, costInsert(queryChar), 1, pos);
        }

        public void tryDelete(int pos, char termChar) {
            replaceIfLess(pos, costDelete(termChar), 0, pos - 1);
        }

        public void tryTranspose(int tPos, String term, int qPos, String query) {
            if (tPos > 1 && qPos > 1) {
                char tChar = term.charAt(tPos - 1);
                char qChar = query.charAt(qPos - 1);
                if (tChar != qChar && tChar == query.charAt(qPos - 2) && qChar == term.charAt(tPos - 2)) {
                    replaceIfLess(tPos, costTransposition(qChar, tChar), 2, tPos - 2);
                }
            }
        }

        public void trySkipWords(int pos) {
            if (pos < lineLen - 2 && spaceLine[pos + 1] < INF_DISTANCE) {
                var dist = costs[0][pos] + WORD_SKIP_DISTANCE;
                for (var k = pos + 1; k < lineLen; ++k) {
                    if (dist < costs[0][k]) {
                        costs[0][k] = dist;
                        starts[0][k] = starts[0][pos];
                    }
                    if (k < lineLen - 1 && spaceLine[k + 1] < INF_DISTANCE) {
                        dist += WORD_SKIP_DISTANCE;
                    }
                }
            }
        }

        protected void replaceIfLess(int pos, int dist, int fromLine, int fromPos) {
            var newDist = costs[fromLine][fromPos] + dist;
            if (newDist < costs[0][pos]) {
                costs[0][pos] = newDist;
                starts[0][pos] = starts[fromLine][fromPos];
            }
        }

        private void fillSpaces(String term) {
            var line = costs[1];

            line[0] = 0;
            int wordCost = WORD_SKIP_DISTANCE;
            for (int i = 0; i < lineLen - 1; ++i) {
                var c = term.charAt(i);
                if (c == ' ' || c == ',') {
                    line[i + 1] = wordCost;
                    wordCost += WORD_SKIP_DISTANCE;
                } else {
                    line[i + 1] = INF_DISTANCE;
                }
            }
        }
    }

    private static class DistanceMatrixExact extends DistanceMatrix {

        public DistanceMatrixExact(String term) {
            super(2, term);
        }

        @Override
        public void trySubstitute(int pos, char termChar, char queryChar) {
            if (termChar == queryChar) {
                replaceIfLess(pos, 0, 1, pos - 1);
            }
        }

        @Override
        public void tryInsert(int pos, char queryChar) {
            if (queryChar == ' ' || queryChar == ',') {
                replaceIfLess(pos, 1, 1, pos);
            }
        }

        @Override
        public void tryDelete(int pos, char termChar) {
            if (termChar == ' ' || Character.getType(termChar) == Character.NON_SPACING_MARK) {
                replaceIfLess(pos, 1, 0, pos - 1);
            }
        }

        @Override
        public void tryTranspose(int tPos, String term, int qPos, String query) {
        }

    }
}
