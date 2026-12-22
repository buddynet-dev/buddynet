package com.amazon.aws.trayapp.source.query.validation;

import net.sf.jsqlparser.expression.AnyComparisonExpression;
import net.sf.jsqlparser.expression.ExpressionVisitorAdapter;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.Select;

/**
 * Visitor that detects subqueries in an expression AST.
 * Used to identify non-parallelizable SQL constructs.
 */
class SubqueryDetector extends ExpressionVisitorAdapter {
    private boolean foundSubquery = false;

    @Override
    public void visit(Select select) {
        foundSubquery = true;
    }

    @Override
    public void visit(ParenthesedSelect parenthesedSelect) {
        foundSubquery = true;
    }

    @Override
    public void visit(AnyComparisonExpression comparison) {
        foundSubquery = true;
    }

    /**
     * Returns true if a subquery was detected during traversal.
     */
    public boolean hasSubquery() {
        return foundSubquery;
    }
}
