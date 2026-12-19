/*
 * This file is part of HortonMachine (http://www.hortonmachine.org)
 * (C) Andrea Antonello - https://g-ant.eu
 *
 * The HortonMachine is free software: you can redistribute it and/or modify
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
package org.hortonmachine.gears.io.geoparquet;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import org.geotools.api.filter.And;
import org.geotools.api.filter.BinaryComparisonOperator;
import org.geotools.api.filter.ExcludeFilter;
import org.geotools.api.filter.Filter;
import org.geotools.api.filter.IncludeFilter;
import org.geotools.api.filter.Not;
import org.geotools.api.filter.Or;
import org.geotools.api.filter.PropertyIsBetween;
import org.geotools.api.filter.PropertyIsEqualTo;
import org.geotools.api.filter.PropertyIsGreaterThan;
import org.geotools.api.filter.PropertyIsGreaterThanOrEqualTo;
import org.geotools.api.filter.PropertyIsLessThan;
import org.geotools.api.filter.PropertyIsLessThanOrEqualTo;
import org.geotools.api.filter.PropertyIsLike;
import org.geotools.api.filter.PropertyIsNotEqualTo;
import org.geotools.api.filter.PropertyIsNull;
import org.geotools.api.filter.expression.Expression;
import org.geotools.api.filter.expression.Literal;
import org.geotools.api.filter.expression.PropertyName;

/**
 * Translation to DuckDB SQL of the parts of a filter on the attributes that DuckDB can evaluate, so
 * that they are applied while reading, as the conditions on the keys of the hive partitions, which
 * make DuckDB skip the folders that can't match.
 *
 * <p>Supported are the comparisons, between, like, is null, and/or/not of a property and a literal
 * number, string or boolean. Everything else, as the functions, the date literals and the
 * spatial filters, is left to be evaluated on the features read.</p>
 *
 * <p>Developed with the assistance of an AI coding agent;
 * design, review and validation by the author.</p>
 *
 * @author Andrea Antonello (https://g-ant.eu)
 */
class GeoParquetFilterSql {

    private final Predicate<String> isAttribute;
    private final Predicate<String> isNumeric;

    /**
     * @param isAttribute tells if a name is a non geometric attribute of the data.
     * @param isNumeric tells if an attribute is a number.
     */
    GeoParquetFilterSql( Predicate<String> isAttribute, Predicate<String> isNumeric ) {
        this.isAttribute = isAttribute;
        this.isNumeric = isNumeric;
    }

    /**
     * @param filter the filter.
     * @return the SQL condition equivalent to the whole filter, <code>null</code> if it can't be
     *          translated.
     */
    String toSql( Filter filter ) {
        if (filter instanceof IncludeFilter) {
            return "TRUE";
        }
        if (filter instanceof ExcludeFilter) {
            return "FALSE";
        }
        if (filter instanceof And) {
            return join(((And) filter).getChildren(), " AND ");
        }
        if (filter instanceof Or) {
            return join(((Or) filter).getChildren(), " OR ");
        }
        if (filter instanceof Not) {
            String child = toSql(((Not) filter).getFilter());
            return child == null ? null : "(NOT " + child + ")";
        }
        if (filter instanceof BinaryComparisonOperator) {
            return comparison((BinaryComparisonOperator) filter);
        }
        if (filter instanceof PropertyIsBetween) {
            PropertyIsBetween between = (PropertyIsBetween) filter;
            String column = column(between.getExpression());
            String lower = literal(between.getLowerBoundary(), column);
            String upper = literal(between.getUpperBoundary(), column);
            if (column == null || lower == null || upper == null) {
                return null;
            }
            return "(" + quote(column) + " BETWEEN " + lower + " AND " + upper + ")";
        }
        if (filter instanceof PropertyIsNull) {
            String column = column(((PropertyIsNull) filter).getExpression());
            return column == null ? null : "(" + quote(column) + " IS NULL)";
        }
        if (filter instanceof PropertyIsLike) {
            return like((PropertyIsLike) filter);
        }
        return null;
    }

    private String join( List<Filter> children, String operator ) {
        List<String> parts = new ArrayList<>();
        for( Filter child : children ) {
            String sql = toSql(child);
            if (sql == null) {
                return null;
            }
            parts.add(sql);
        }
        return "(" + String.join(operator, parts) + ")";
    }

    private String comparison( BinaryComparisonOperator comparison ) {
        String operator;
        if (comparison instanceof PropertyIsEqualTo) {
            operator = "=";
        } else if (comparison instanceof PropertyIsNotEqualTo) {
            operator = "<>";
        } else if (comparison instanceof PropertyIsLessThan) {
            operator = "<";
        } else if (comparison instanceof PropertyIsLessThanOrEqualTo) {
            operator = "<=";
        } else if (comparison instanceof PropertyIsGreaterThan) {
            operator = ">";
        } else if (comparison instanceof PropertyIsGreaterThanOrEqualTo) {
            operator = ">=";
        } else {
            return null;
        }
        Expression left = comparison.getExpression1();
        Expression right = comparison.getExpression2();
        if (left instanceof Literal && right instanceof PropertyName) {
            // literal first: swap the sides and mirror the operator
            Expression swap = left;
            left = right;
            right = swap;
            operator = switch (operator) {
            case "<" -> ">";
            case "<=" -> ">=";
            case ">" -> "<";
            case ">=" -> "<=";
            default -> operator;
            };
        }
        String column = column(left);
        String value = literal(right, column);
        if (column == null || value == null) {
            return null;
        }
        // the case insensitive comparisons of texts are left to the features
        if (!comparison.isMatchingCase() && !isNumeric.test(column)) {
            return null;
        }
        return "(" + quote(column) + " " + operator + " " + value + ")";
    }

    private String like( PropertyIsLike like ) {
        String column = column(like.getExpression());
        if (column == null || like.getLiteral() == null || like.getWildCard().length() != 1
                || like.getSingleChar().length() != 1 || like.getEscape().length() != 1) {
            return null;
        }
        char multi = like.getWildCard().charAt(0);
        char single = like.getSingleChar().charAt(0);
        char escape = like.getEscape().charAt(0);
        String pattern = like.getLiteral();
        StringBuilder sql = new StringBuilder();
        for( int i = 0; i < pattern.length(); i++ ) {
            char c = pattern.charAt(i);
            if (c == escape && i + 1 < pattern.length()) {
                // the next character literally
                appendLiteral(sql, pattern.charAt(++i));
            } else if (c == multi) {
                sql.append('%');
            } else if (c == single) {
                sql.append('_');
            } else {
                appendLiteral(sql, c);
            }
        }
        String operator = like.isMatchingCase() ? " LIKE " : " ILIKE ";
        return "(CAST(" + quote(column) + " AS VARCHAR)" + operator + quoteString(sql.toString()) + " ESCAPE '\\')";
    }

    private static void appendLiteral( StringBuilder sql, char c ) {
        if (c == '%' || c == '_' || c == '\\') {
            sql.append('\\');
        }
        sql.append(c);
    }

    /**
     * @return the name of the attribute of a property, <code>null</code> if not a property of a non
     *          geometric attribute.
     */
    private String column( Expression expression ) {
        if (!(expression instanceof PropertyName)) {
            return null;
        }
        String name = ((PropertyName) expression).getPropertyName();
        return name != null && isAttribute.test(name) ? name : null;
    }

    /**
     * @param column the attribute compared to, can be <code>null</code>.
     * @return the SQL of a literal, <code>null</code> if not supported.
     */
    private String literal( Expression expression, String column ) {
        if (!(expression instanceof Literal) || column == null) {
            return null;
        }
        Object value = ((Literal) expression).getValue();
        if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            return Double.isFinite(d) ? value.toString() : null;
        }
        if (value instanceof Boolean) {
            return ((Boolean) value) ? "TRUE" : "FALSE";
        }
        if (value instanceof String) {
            String text = (String) value;
            if (isNumeric.test(column)) {
                // a number written as text, else DuckDB would fail on the conversion
                try {
                    Double.parseDouble(text.trim());
                    return text.trim();
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            return quoteString(text);
        }
        return null;
    }

    static String quote( String name ) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    static String quoteString( String text ) {
        return "'" + text.replace("'", "''") + "'";
    }
}
