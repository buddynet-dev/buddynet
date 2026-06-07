package com.amazon.aws.tray_app.source.query.validation;

import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.ExpressionVisitorAdapter;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;

/**
 * Visitor that detects subqueries in an expression AST.
 * Used to identify non-parallelizable SQL constructs.
 */
class SubqueryDetector extends ExpressionVisitorAdapter {
    private boolean foundSubquery = false;
    
    @Override
    public void visit(ParenthesedSelect parenthesedSelect) {
        foundSubquery = true;
    }
    
    @Override
    public void visit(InExpression inExpression) {
        Expression rightExpr = inExpression.getRightExpression();
        if (rightExpr instanceof ParenthesedSelect) {
            foundSubquery = true;
        }
    }
    
    /**
     * Returns true if a subquery was detected during traversal.
     */
    public boolean hasSubquery() {
        return foundSubquery;
    }
}
