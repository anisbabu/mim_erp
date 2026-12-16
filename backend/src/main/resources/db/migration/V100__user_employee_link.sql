-- Link a login user to their HR employee record, so the sales screen knows which customers are the
-- salesperson's own (customer.salesperson_id points at employee). Optional; one employee per user.
ALTER TABLE app_user ADD COLUMN employee_id UUID REFERENCES employee(id);
CREATE UNIQUE INDEX uq_app_user_employee ON app_user(employee_id) WHERE employee_id IS NOT NULL;
