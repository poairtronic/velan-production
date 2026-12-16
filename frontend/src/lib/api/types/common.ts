export interface FieldError {
  field: string;
  message: string;
}

export interface ErrorResponse {
  status: number;
  code: string;
  message: string;
  fieldErrors: FieldError[];
  correlationId: string;
  timestamp: string;
}

export interface PageResult<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}
