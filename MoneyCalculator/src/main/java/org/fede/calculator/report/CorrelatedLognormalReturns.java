/*
 * Copyright (C) 2026 fede
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.fede.calculator.report;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;
import java.util.random.RandomGeneratorFactory;
import org.fede.calculator.money.series.SeriesReader;

/**
 * Annual real returns with geometric mean anchored at the expected CAPE return
 * {@code g}: {@code 1+R = exp(μ + σ Z)} with {@code μ = ln(1+g)}, so the sample
 * geometric mean of {@code 1+R} converges to {@code 1+g}. Equity and bonds share
 * correlated Gaussian shocks (Cholesky on the correlation matrix); cash is
 * deterministic.
 *
 * <p>Properties (see {@code environment.properties}):
 * {@code mc.vol.us/exus/em/bonds/cash},
 * {@code mc.corr.us.exus}, {@code mc.corr.us.em}, {@code mc.corr.exus.em},
 * {@code mc.corr.us.bonds}, {@code mc.corr.exus.bonds}, {@code mc.corr.em.bonds}.
 */
public final class CorrelatedLognormalReturns {

    private static final int US = 0;
    private static final int EX_US = 1;
    private static final int EM = 2;
    private static final int BONDS = 3;
    private static final int N = 4;
    private static final MathContext MC = MathContext.DECIMAL64;

    private final double[] mu;
    private final double[] sigma;
    private final double[][] chol;
    private final BigDecimal cashReturn;
    private final RandomGenerator rng;
    private final VolCorr params;

    public CorrelatedLognormalReturns(YearReturns expectedGeometric, Long seed) {
        this(VolCorr.read(), expectedGeometric, seed);
    }

    private CorrelatedLognormalReturns(
            VolCorr params, YearReturns expectedGeometric, Long seed) {
        this(
                new double[]{
                    muLog(expectedGeometric.us()),
                    muLog(expectedGeometric.exUs()),
                    muLog(expectedGeometric.em()),
                    muLog(expectedGeometric.bonds())
                },
                new double[]{
                    params.volUs(),
                    params.volExUs(),
                    params.volEm(),
                    params.volBonds()
                },
                cholesky(params.correlation()),
                expectedGeometric.cash(),
                params,
                seed);
    }

    /**
     * Same calibration ({@code μ}, {@code σ}, Cholesky, cash) with an independent
     * RNG. Safe to share the prototype across threads and call this per path.
     */
    public CorrelatedLognormalReturns withSeed(long seed) {
        return new CorrelatedLognormalReturns(
                this.mu, this.sigma, this.chol, this.cashReturn, this.params, seed);
    }

    private CorrelatedLognormalReturns(
            double[] mu,
            double[] sigma,
            double[][] chol,
            BigDecimal cashReturn,
            VolCorr params,
            Long seed) {
        this.mu = mu;
        this.sigma = sigma;
        this.chol = chol;
        this.cashReturn = cashReturn;
        this.params = params;
        this.rng = rngFor(seed);
    }

    public VolCorr params() {
        return this.params;
    }
    
    private static RandomGenerator rngFor(Long seed) {
        RandomGeneratorFactory<RandomGenerator> factory =
                RandomGeneratorFactory.of("L64X128MixRandom");
    
        return seed == null
                ? factory.create()
                : factory.create(seed);
    }

    public List<YearReturns> path(int years) {
        final var list = new ArrayList<YearReturns>(years);
        for (var i = 0; i < years; i++) {
            list.add(this.next());
        }
        return list;
    }

    public YearReturns next() {
        final var z = this.correlatedNormals();
        return new YearReturns(
                toReturn(this.mu[US], this.sigma[US], z[US]),
                toReturn(this.mu[EX_US], this.sigma[EX_US], z[EX_US]),
                toReturn(this.mu[EM], this.sigma[EM], z[EM]),
                toReturn(this.mu[BONDS], this.sigma[BONDS], z[BONDS]),
                this.cashReturn);
    }

    private double[] correlatedNormals() {
        final var eps = new double[N];
        for (var i = 0; i < N; i++) {
            eps[i] = this.rng.nextGaussian();
        }
        final var z = new double[N];
        for (var i = 0; i < N; i++) {
            var sum = 0.0d;
            for (var j = 0; j <= i; j++) {
                sum += this.chol[i][j] * eps[j];
            }
            z[i] = sum;
        }
        return z;
    }

    private static BigDecimal toReturn(double mu, double sigma, double z) {
        return BigDecimal.valueOf(Math.exp(mu + sigma * z) - 1.0d);
    }

    private static double muLog(BigDecimal geometricReturn) {
        final var onePlusG = BigDecimal.ONE.add(geometricReturn, MC);
        if (onePlusG.signum() <= 0) {
            throw new IllegalArgumentException(
                    "Geometric return must be > -1 for lognormal calibration: " + geometricReturn);
        }
        return Math.log(onePlusG.doubleValue());
    }

    private static double[][] cholesky(double[][] corr) {
        final var L = new double[N][N];
        for (var i = 0; i < N; i++) {
            for (var j = 0; j <= i; j++) {
                var sum = corr[i][j];
                for (var k = 0; k < j; k++) {
                    sum -= L[i][k] * L[j][k];
                }
                if (i == j) {
                    if (sum <= 0.0d) {
                        throw new IllegalArgumentException(
                                "Correlation matrix is not positive definite at diagonal " + i);
                    }
                    L[i][j] = Math.sqrt(sum);
                } else {
                    L[i][j] = sum / L[j][j];
                }
            }
        }
        return L;
    }

    public record VolCorr(
            double volUs,
            double volExUs,
            double volEm,
            double volBonds,
            double volCash,
            double corrUsExUs,
            double corrUsEm,
            double corrExUsEm,
            double corrUsBonds,
            double corrExUsBonds,
            double corrEmBonds) {

        static VolCorr read() {
            return new VolCorr(
                    SeriesReader.readBigDecimal("mc.vol.us").doubleValue(),
                    SeriesReader.readBigDecimal("mc.vol.exus").doubleValue(),
                    SeriesReader.readBigDecimal("mc.vol.em").doubleValue(),
                    SeriesReader.readBigDecimal("mc.vol.bonds").doubleValue(),
                    SeriesReader.readBigDecimal("mc.vol.cash").doubleValue(),
                    SeriesReader.readBigDecimal("mc.corr.us.exus").doubleValue(),
                    SeriesReader.readBigDecimal("mc.corr.us.em").doubleValue(),
                    SeriesReader.readBigDecimal("mc.corr.exus.em").doubleValue(),
                    SeriesReader.readBigDecimal("mc.corr.us.bonds").doubleValue(),
                    SeriesReader.readBigDecimal("mc.corr.exus.bonds").doubleValue(),
                    SeriesReader.readBigDecimal("mc.corr.em.bonds").doubleValue());
        }

        double[][] correlation() {
            return new double[][]{
                {1.0d, this.corrUsExUs, this.corrUsEm, this.corrUsBonds},
                {this.corrUsExUs, 1.0d, this.corrExUsEm, this.corrExUsBonds},
                {this.corrUsEm, this.corrExUsEm, 1.0d, this.corrEmBonds},
                {this.corrUsBonds, this.corrExUsBonds, this.corrEmBonds, 1.0d}
            };
        }
    }
}
