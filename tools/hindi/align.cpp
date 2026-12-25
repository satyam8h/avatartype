// Copyright (C) 2026 The Avatartype authors. All rights reserved.
//
// Learns how the units of Hindi words are spelled in Latin letters (expectation maximisation, single letters to letter
// groups). stdin: "latin<TAB>weight<TAB>unit unit unit" (numbers). stdout: "unit<TAB>letters<TAB>count".
#include <array>
#include <cmath>
#include <iostream>
#include <map>
#include <sstream>
#include <string>
#include <unordered_map>
#include <vector>
using namespace std;
static const int MAX = 4;
struct Pair { string latin; float weight; vector<int> units; };
int main(int argc, char **argv) {
    const int rounds = argc > 1 ? atoi(argv[1]) : 8;
    vector<Pair> pairs;
    string line;
    int unitCount = 0;
    while (getline(cin, line)) {
        istringstream in(line);
        Pair p; int u;
        in >> p.latin >> p.weight;
        while (in >> u) { p.units.push_back(u); unitCount = max(unitCount, u + 1); }
        pairs.push_back(p);
    }
    vector<unordered_map<string, double>> prob(unitCount), last;
    static const double START[MAX + 1] = {0.12, 0.5, 0.25, 0.08, 0.02};
    for (int round = 0; round < rounds; round++) {
        vector<unordered_map<string, double>> count(unitCount);
        double sum = 0; long used = 0;
        for (const Pair &p : pairs) {
            const int n = p.units.size(), m = p.latin.size();
            auto of = [&](int i, int from, int len) {
                if (round == 0) return START[len];
                auto &t = prob[p.units[i]];
                auto it = t.find(p.latin.substr(from, len));
                return it == t.end() ? 0.0 : it->second;
            };
            vector<vector<double>> f(n + 1, vector<double>(m + 1)), b = f;
            vector<vector<array<double, MAX + 1>>> e(n, vector<array<double, MAX + 1>>(m + 1));
            f[0][0] = 1; b[n][m] = 1;
            for (int i = 0; i < n; i++) for (int j = 0; j <= m; j++) for (int l = 0; l <= MAX && j + l <= m; l++) {
                e[i][j][l] = of(i, j, l);
                f[i + 1][j + l] += f[i][j] * e[i][j][l];
            }
            if (f[n][m] < 1e-200) continue;
            for (int i = n - 1; i >= 0; i--) for (int j = 0; j <= m; j++) for (int l = 0; l <= MAX && j + l <= m; l++)
                b[i][j] += e[i][j][l] * b[i + 1][j + l];
            const double all = f[n][m];
            sum += log(all); used++;
            for (int i = 0; i < n; i++) for (int j = 0; j <= m; j++) if (f[i][j] > 0) for (int l = 0; l <= MAX && j + l <= m; l++) {
                const double g = f[i][j] * e[i][j][l] * b[i + 1][j + l] / all;
                if (g > 1e-6) count[p.units[i]][p.latin.substr(j, l)] += g * p.weight;
            }
        }
        for (int u = 0; u < unitCount; u++) {
            double s = 0;
            for (auto &c : count[u]) s += c.second;
            prob[u].clear();
            for (auto &c : count[u]) if (c.second > s * 2e-5 && c.second > 0.3) prob[u][c.first] = c.second / s;
        }
        last = count;
        cerr << "round " << round << ": " << sum / used << " per word, " << used << " words\n";
    }
    for (int u = 0; u < unitCount; u++) for (auto &p : prob[u])
        cout << u << '\t' << (p.first.empty() ? "-" : p.first) << '\t' << last[u][p.first] << '\n';
}
