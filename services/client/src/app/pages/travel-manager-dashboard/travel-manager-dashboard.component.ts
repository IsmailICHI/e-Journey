import { CommonModule } from '@angular/common';
import { Component, OnInit, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { NavbarComponent } from '../../shared/navbar/navbar.component';
import { ImageFallbackDirective } from '../../shared/image-fallback.directive';
import { getApiErrorMessage } from '../../core/interceptors/api-error';
import { BookingResponse, FeedbackResponse, PaymentAnalyticsResponse } from '../../core/models/booking.model';
import { TravelRequest, TravelResponse } from '../../core/models/travel.model';
import { UserProfileResponse } from '../../core/models/user.model';
import { AuthService } from '../../core/services/auth.service';
import { BookingService } from '../../core/services/booking.service';
import { ConfirmationService } from '../../core/services/confirmation.service';
import { FeedbackService } from '../../core/services/feedback.service';
import { PaymentService } from '../../core/services/payment.service';
import { TravelService } from '../../core/services/travel.service';
import { UserService } from '../../core/services/user.service';

@Component({
  selector: 'app-travel-manager-dashboard',
  standalone: true,
  imports: [CommonModule, FormsModule, NavbarComponent, RouterLink, ImageFallbackDirective],
  templateUrl: './travel-manager-dashboard.component.html'
})
export class TravelManagerDashboardComponent implements OnInit {
  private readonly travelService = inject(TravelService);
  private readonly bookingService = inject(BookingService);
  private readonly authService = inject(AuthService);
  private readonly confirmation = inject(ConfirmationService);
  readonly feedback = inject(FeedbackService);
  private readonly paymentService = inject(PaymentService);
  private readonly userService = inject(UserService);
  readonly Math = Math;
  readonly minTravelDate = new Date(Date.now() - new Date().getTimezoneOffset() * 60_000).toISOString().slice(0, 10);
  travels: TravelResponse[] = [];
  bookings: BookingResponse[] = [];
  feedbackEntries: FeedbackResponse[] = [];
  analytics: PaymentAnalyticsResponse | null = null;
  readonly travelerProfiles: Record<number, UserProfileResponse> = {};
  readonly profileLoadingIds = new Set<number>();
  readonly unsubscribingIds = new Set<number>();
  loading = false;
  loadingBookings = false;
  loadingFeedback = false;
  loadingAnalytics = false;
  saving = false;
  deletingId: number | null = null;
  page = 0;
  totalTravels = 0;
  isEditorOpen = false;
  editingTravelId: number | null = null;
  errorMessage = '';
  successMessage = '';
  form = this.emptyForm();

  get activeSubscribers(): BookingResponse[] {
    return this.bookings.filter((booking) =>
      booking.status !== 'CANCELLED' && booking.userId !== this.authService.userId);
  }

  get travelerCount(): number {
    return new Set(this.activeSubscribers.map((booking) => booking.userId)).size;
  }

  get averageRating(): number | null {
    if (this.feedbackEntries.length === 0) {
      return null;
    }
    return this.feedbackEntries.reduce((total, entry) => total + entry.rating, 0) / this.feedbackEntries.length;
  }

  get maxMonthlyIncome(): number {
    return Math.max(0, ...((this.analytics?.monthlyIncome ?? []).map((month) => month.income)));
  }

  travelTitle(travelId: number): string {
    return this.travels.find((travel) => travel.travelId === travelId)?.title ?? `Journey #${travelId}`;
  }

  ngOnInit(): void {
    this.loadTravels();
    this.loadManagerData();
  }

  loadManagerData(): void {
    this.loadManagerBookings();
    this.loadManagerFeedback();
    this.loadManagerAnalytics();
  }

  private loadManagerBookings(): void {
    this.loadingBookings = true;
    this.bookingService.getManagerBookings().subscribe({
      next: (bookings) => {
        this.bookings = bookings;
        this.loadingBookings = false;
        this.loadTravelerProfiles();
      },
      error: (error: unknown) => {
        this.reportError(error, 'Bookings Load Failed');
        this.loadingBookings = false;
      }
    });
  }

  private loadTravelerProfiles(): void {
    this.activeSubscribers.forEach((booking) => {
      if (this.travelerProfiles[booking.id] || this.profileLoadingIds.has(booking.id)) {
        return;
      }
      this.profileLoadingIds.add(booking.id);
      this.userService.getTravelerProfileForBooking(booking.id).subscribe({
        next: (profile) => {
          this.travelerProfiles[booking.id] = profile;
          this.profileLoadingIds.delete(booking.id);
        },
        error: (error: unknown) => {
          this.reportError(error, 'Traveler Profile Load Failed');
          this.profileLoadingIds.delete(booking.id);
        }
      });
    });
  }

  private loadManagerFeedback(): void {
    this.loadingFeedback = true;
    this.bookingService.getManagerFeedback().subscribe({
      next: (entries) => {
        this.feedbackEntries = entries;
        this.loadingFeedback = false;
      },
      error: (error: unknown) => {
        this.reportError(error, 'Feedback Load Failed');
        this.loadingFeedback = false;
      }
    });
  }

  private loadManagerAnalytics(): void {
    this.loadingAnalytics = true;
    this.paymentService.getManagerAnalytics(3).subscribe({
      next: (analytics) => {
        this.analytics = analytics;
        this.loadingAnalytics = false;
      },
      error: (error: unknown) => {
        this.reportError(error, 'Analytics Load Failed');
        this.loadingAnalytics = false;
      }
    });
  }

  async unsubscribeTraveler(booking: BookingResponse): Promise<void> {
    const name = this.travelerProfiles[booking.id]?.fullName ?? `traveler #${booking.userId}`;
    let confirmed: boolean;
    try {
      confirmed = await this.confirmation.confirm({
        title: 'Unsubscribe this traveler?',
        message: `Remove ${name} from "${booking.travelTitle ?? 'this journey'}"? Only unpaid bookings can be removed.`,
        confirmLabel: 'UNSUBSCRIBE',
        tone: 'danger'
      });
    } catch (error) {
      this.reportError(error, 'Unsubscribe Failed');
      return;
    }
    if (!confirmed) {
      return;
    }
    this.unsubscribingIds.add(booking.id);
    this.errorMessage = '';
    this.bookingService.unsubscribeTraveler(booking.id).subscribe({
      next: () => {
        this.successMessage = `${name} was unsubscribed from this journey.`;
        this.feedback.showSuccess(this.successMessage, 'Traveler Unsubscribed');
        this.unsubscribingIds.delete(booking.id);
        this.loadManagerBookings();
      },
      error: (error: unknown) => {
        this.reportError(error, 'Unsubscribe Failed');
        this.unsubscribingIds.delete(booking.id);
      }
    });
  }

  get activeThisPage(): number {
    const today = new Date().toISOString().slice(0, 10);
    return this.travels.filter((travel) => !travel.endDate || travel.endDate >= today).length;
  }

  loadTravels(page = this.page): void {
    this.loading = true;
    this.errorMessage = '';
    this.travelService.getTravels(page).subscribe({
      next: (result) => {
        this.travels = result.content;
        this.totalTravels = result.totalElements;
        this.page = result.page;
        this.loading = false;
      },
      error: (error: unknown) => {
        this.reportError(error, 'Travel List Load Failed');
        this.loading = false;
      }
    });
  }

  openCreate(): void {
    this.editingTravelId = null;
    this.form = this.emptyForm();
    this.errorMessage = '';
    this.isEditorOpen = true;
  }

  openEdit(travel: TravelResponse): void {
    this.editingTravelId = travel.travelId;
    this.form = {
      title: travel.title,
      city: travel.city,
      country: travel.country,
      description: travel.description ?? '',
      imageUrl: travel.imageUrl ?? '',
      duration: travel.duration,
      destinations: travel.destinations.join(', '),
      startDate: travel.startDate ?? '',
      endDate: travel.endDate ?? '',
      accommodation: travel.accommodation ?? '',
      transportation: travel.transportation ?? '',
      paymentMethod: travel.paymentMethod ?? 'PayPal',
      priceMad: travel.priceMad ?? 0,
      activities: travel.itinerary.flatMap((entry) => entry.activities).join('\n')
    };
    this.errorMessage = '';
    this.isEditorOpen = true;
  }

  closeEditor(): void {
    if (!this.saving) {
      this.isEditorOpen = false;
    }
  }

  saveTravel(): void {
    if (this.saving) {
      return;
    }
    const validationErrors = this.travelFormValidationErrors();
    if (Object.keys(validationErrors).length > 0) {
      this.errorMessage = 'Please correct the travel details listed in the alert.';
      this.feedback.showError(
        'The travel could not be saved. Review these fields and try again.',
        'Travel Validation Failed',
        validationErrors,
        400
      );
      return;
    }
    const activities = this.form.activities.split(/\r?\n/).map((activity) => activity.trim()).filter(Boolean);
    const request: TravelRequest = {
      ...this.form,
      title: this.form.title.trim(),
      city: this.form.city.trim(),
      country: this.form.country.trim(),
      description: this.form.description.trim(),
      imageUrl: this.form.imageUrl.trim(),
      accommodation: this.form.accommodation.trim(),
      transportation: this.form.transportation.trim(),
      destinations: this.form.destinations.split(',').map((item) => item.trim()).filter(Boolean),
      itinerary: activities.length
        ? [{ dayNumber: 1, title: 'Activities', description: '', activities }]
        : []
    };
    this.saving = true;
    this.errorMessage = '';
    const save = this.editingTravelId === null
      ? this.travelService.createTravel(request)
      : this.travelService.updateTravel(this.editingTravelId, request);
    save.subscribe({
      next: (travel) => {
        this.successMessage = `${travel.title} ${this.editingTravelId === null ? 'created' : 'updated'} successfully.`;
        this.feedback.showSuccess(this.successMessage, this.editingTravelId === null ? 'Travel Created' : 'Travel Updated');
        this.isEditorOpen = false;
        this.saving = false;
        this.loadTravels(this.page);
      },
      error: (error: unknown) => {
        this.reportError(error, this.editingTravelId === null ? 'Create Travel Failed' : 'Update Travel Failed');
        this.saving = false;
      }
    });
  }

  async deleteTravel(travel: TravelResponse): Promise<void> {
    let confirmed: boolean;
    try {
      confirmed = await this.confirmation.confirm({
        title: 'Delete this journey?',
        message: `Delete "${travel.title}"? This action cannot be undone.`,
        confirmLabel: 'DELETE JOURNEY',
        tone: 'danger'
      });
    } catch (error) {
      this.reportError(error, 'Delete Travel Failed');
      return;
    }
    if (!confirmed) {
      return;
    }
    this.deletingId = travel.travelId;
    this.errorMessage = '';
    this.travelService.deleteTravel(travel.travelId).subscribe({
      next: () => {
        this.successMessage = `${travel.title} was deleted.`;
        this.feedback.showSuccess(`Travel "${travel.title}" was permanently deleted.`, 'Travel Deleted');
        this.deletingId = null;
        if (this.travels.length === 1 && this.page > 0) {
          this.loadTravels(this.page - 1);
        } else {
          this.loadTravels(this.page);
        }
      },
      error: (error: unknown) => {
        this.reportError(error, 'Delete Travel Failed');
        this.deletingId = null;
      }
    });
  }

  private travelFormValidationErrors(): Record<string, string> {
    const form = this.form;
    const today = new Date();
    today.setHours(0, 0, 0, 0);
    const startDate = form.startDate ? new Date(`${form.startDate}T00:00:00`) : null;
    const endDate = form.endDate ? new Date(`${form.endDate}T00:00:00`) : null;
    const errors: Record<string, string> = {};
    const title = form.title.trim();
    const city = form.city.trim();
    const country = form.country.trim();
    const accommodation = form.accommodation.trim();
    const transportation = form.transportation.trim();
    const destinations = form.destinations.split(',').map((item) => item.trim()).filter(Boolean);
    const activities = form.activities.split(/\r?\n/).map((activity) => activity.trim()).filter(Boolean);

    if (title.length < 3 || title.length > 20) errors['Journey title'] = 'Enter 3–20 characters.';
    else if (!/^[A-Za-z0-9\s]+$/.test(title)) errors['Journey title'] = 'Use letters, numbers, and spaces only.';
    if (city.length < 2 || city.length > 20) errors['City'] = 'Enter 2–20 characters.';
    else if (!/^[A-Za-z\s]+$/.test(city)) errors['City'] = 'Use letters and spaces only.';
    if (country.length < 2 || country.length > 20) errors['Country'] = 'Enter 2–20 characters.';
    else if (!/^[A-Za-z\s]+$/.test(country)) errors['Country'] = 'Use letters and spaces only.';
    if (form.description.length > 200) errors['Description'] = 'Use no more than 200 characters.';
    else if (!/^[A-Za-z0-9\s.,!?'-]*$/.test(form.description)) errors['Description'] = 'Use letters, numbers, spaces, and basic punctuation only.';
    if (form.imageUrl.length > 500) errors['Image URL'] = 'Use no more than 500 characters.';
    else if (form.imageUrl && !/^https?:\/\/.+/i.test(form.imageUrl.trim())) errors['Image URL'] = 'Enter an HTTP or HTTPS URL.';
    if (!Number.isInteger(Number(form.duration)) || Number(form.duration) < 1 || Number(form.duration) > 30) {
      errors['Duration (days)'] = 'Enter a whole number from 1 to 30.';
    }
    if (!Number.isFinite(Number(form.priceMad)) || Number(form.priceMad) <= 0) errors['Price (MAD)'] = 'Enter a price greater than 0.';
    if (destinations.length > 10) errors['Destinations'] = 'List no more than 10 destinations.';
    else if (destinations.some((destination) => destination.length > 30)) errors['Destinations'] = 'Each destination must be 30 characters or fewer.';
    if (!startDate || Number.isNaN(startDate.getTime())) errors['Start date'] = 'Choose a start date.';
    else if (startDate <= today) errors['Start date'] = 'Choose a date after today.';
    if (!endDate || Number.isNaN(endDate.getTime())) errors['End date'] = 'Choose an end date.';
    else if (endDate <= today) errors['End date'] = 'Choose a date after today.';
    else if (startDate && endDate < startDate) errors['End date'] = 'Must be on or after the start date.';
    if (form.startDate && form.endDate && Number.isInteger(Number(form.duration))
      && Number.isFinite(Date.parse(`${form.startDate}T00:00:00Z`))
      && Number.isFinite(Date.parse(`${form.endDate}T00:00:00Z`))) {
      const daysBetween = (Date.parse(`${form.endDate}T00:00:00Z`) - Date.parse(`${form.startDate}T00:00:00Z`)) / 86_400_000;
      if (daysBetween >= 0 && Number(form.duration) > daysBetween) {
        errors['Duration (days)'] = `Cannot exceed the ${daysBetween} days between the start and end dates.`;
      }
    }
    if (!accommodation) errors['Accommodation'] = 'Enter accommodation details.';
    else if (accommodation.length > 30) errors['Accommodation'] = 'Use no more than 30 characters.';
    else if (!/^[A-Za-z0-9\s.,'-]*$/.test(accommodation)) errors['Accommodation'] = 'Use letters, numbers, spaces, and basic punctuation only.';
    if (!transportation) errors['Transportation'] = 'Enter transportation details.';
    else if (transportation.length > 20) errors['Transportation'] = 'Use no more than 20 characters.';
    else if (!/^[A-Za-z0-9\s.,'-]*$/.test(transportation)) errors['Transportation'] = 'Use letters, numbers, spaces, and basic punctuation only.';
    if (!['PayPal', 'Stripe'].includes(form.paymentMethod)) errors['Preferred payment'] = 'Choose PayPal or Stripe.';
    if (form.activities.length > 5000) errors['Activities'] = 'Use no more than 5,000 characters in total.';
    else if (activities.length > 50) errors['Activities'] = 'List no more than 50 activities.';
    else if (activities.some((activity) => activity.length > 255)) errors['Activities'] = 'Keep each activity to 255 characters or fewer.';
    return errors;
  }

  private reportError(error: unknown, title: string): void {
    this.errorMessage = getApiErrorMessage(error);
    this.feedback.showFromApiError(error, title);
  }

  private emptyForm() {
    return {
      title: '',
      city: '',
      country: '',
      description: '',
      imageUrl: '',
      duration: 1,
      destinations: '',
      startDate: '',
      endDate: '',
      accommodation: '',
      transportation: '',
      paymentMethod: 'PayPal',
      priceMad: 0,
      activities: ''
    };
  }
}
